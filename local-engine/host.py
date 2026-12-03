"""One private Salasasa rules process per Minecraft table. Transport: UTF-8 JSONL."""
import argparse
import asyncio
import json
import logging
import os
import random
import sys
import uuid
from pathlib import Path
from types import SimpleNamespace


def emit(event, **data):
    print(json.dumps({"event": event, **data}, ensure_ascii=True,
                     separators=(",", ":")), flush=True, file=OUTPUT)


OUTPUT = sys.stdout
# One process per table; keep calculation on this isolated worker.
os.environ["MAHJONG_CPU_BUDGET"] = "1"
# Each table already has a dedicated rules process. Run native bot calculations on
# its single background worker; inherited Windows stdio can stall a nested child
# before it reaches Python when the JSONL command reader is waiting on stdin.
os.environ["BOT_CPU_EXECUTOR"] = "thread"
os.environ["BOT_CPU_WORKERS"] = "1"
# Some editions of the upstream calculator print diagnostics directly.
sys.stdout = sys.stderr


class SeatTransport:
    def __init__(self, seat, table, event="packet"):
        self.table = table
        self.seat = seat
        self.event = event

    async def send_json(self, packet):
        if packet.get("type", "").endswith(("game_start", "switch_seat")):
            self.table.sync_seating()
        emit(self.event, player=self.seat, packet=packet)


class LocalRecordStore:
    """Ephemeral games have no ranked points, accounts or database record IDs."""
    def get_rank_data(self, _user_id):
        return {}

    def store_guobiao_game_record(self, *_args, **_kwargs):
        return None


class Table:
    def __init__(self):
        self.game = None
        self.gamestate_id_to_game_state = {}
        self.server = SimpleNamespace(players={}, user_id_to_connection={},
                                      gamestate_manager=self, friend_manager=None,
                                      match_manager=None, db_manager=LocalRecordStore(),
                                      room_manager=SimpleNamespace(rooms={}))
        self.task = None
        self.observers = {}
        self.relays = {}
        self.next_observer_id = 1001
        self.seats = {}
        self.last_order = None

    def get_game_state_by_gamestate_id(self, gid):
        return self.gamestate_id_to_game_state.get(gid)

    async def cleanup_game_state_complete(self, gamestate_id):
        game = self.gamestate_id_to_game_state.pop(gamestate_id, None)
        if game is not None:
            await game.cleanup_game_state()
            if getattr(game, "close_reason", None) == "all_humans_offline":
                emit("ended", game=gamestate_id, message="本桌真人玩家均已离线")

    async def start(self, command):
        from server.game_calculation.game_calculation_service import GameCalculationService
        from server.room.room_validators import GBRoomValidator, RiichiRoomValidator, SichuanRoomValidator

        if self.game:
            raise ValueError("One match per host")
        seats = command["players"]
        identities = [str(uuid.UUID(seat["uuid"])) for seat in seats]
        if len(seats) != 4 or len(set(identities)) != 4:
            raise ValueError("Four distinct Minecraft seats are required")
        preset = command["preset"]
        options = command.get("options", {})
        if preset in {"sichuan", "sichuan_exchange"}:
            from server.gamestate.game_sichuan.SichuanGameState import SichuanGameState
            from server.gamestate.game_sichuan.SbrExchangeGameState import SbrExchangeGameState
            rule = "sichuan"
            cls = SichuanGameState if preset == "sichuan" else SbrExchangeGameState
            config = dict(game_round=1, tips=True, round_timer=20, step_timer=5,
                          hepai_limit=0, blood_battle=True, real_time=False, tactical_grace_seconds=5)
        elif preset in {"majsoul", "tenhou"}:
            from server.game_calculation.riichi.rule_config import preset_room_config, normalize_riichi_config
            from server.gamestate.game_riichi.RiichiGameState import RiichiGameState
            rule = "riichi"
            cls = RiichiGameState
            config = dict(tips=True, step_timer=5, round_timer=20)
            config.update(preset_room_config(preset))
            config.setdefault("game_round", 1)
        elif preset in {"beginner", "intermediate", "advanced", "mcrpl"}:
            from server.gamestate.game_guobiao.GuobiaoGameState import GuobiaoGameState
            from server.match.rank_calculator import queue_type_to_room_config
            rule = "guobiao"
            cls = GuobiaoGameState
            base_tier = "advanced" if preset == "mcrpl" else preset
            config = queue_type_to_room_config(base_tier + "_dongfeng")
        else:
            raise ValueError("Unknown rule preset")
        config.update({k: v for k, v in options.items() if k in config or k in {
            "game_round", "tips", "count_tips", "pointer_tips", "claim_protection",
            "step_timer", "round_timer", "random_seed", "show_moqie_hint", "cuohe_type",
            "hepai_limit", "open_cuohe", "use_flowers", "tian_di_ren_he", "starting_score",
            "jinluo_mode", "jinluo_weather",
            "dora_tips", "tactical_call", "allow_spectator"}})
        if rule == "guobiao":
            from server.game_calculation.guobiao_jinluo import validate_room_config
            validate_room_config("guobiao/standard", config.get("jinluo_mode", False),
                                 config.get("jinluo_weather", "dragon_pairs"))
            if config.get("jinluo_mode"):
                config.update(open_cuohe=True, hepai_limit=8, tian_di_ren_he=True)
        if rule == "riichi":
            detail = preset_room_config(preset)["detailed_config"]
            detail.update(options.get("detailed_config", {}))
            config["detailed_config"] = normalize_riichi_config(detail, "riichi/standard")
        config["sub_rule"] = "sichuan/xuezhan_exchange" if preset == "sichuan_exchange" else rule + "/standard"
        config["room_name"] = options.get("roomname", "Minecraft")
        if rule == "sichuan":
            from server.room.sichuan_timing import timing_config
            timing_config(config["sub_rule"], config)
        else:
            config["hepai_limit"] = max(1, min(64, config.get("hepai_limit", 8 if rule == "guobiao" else 1)))
        validators = {"guobiao": GBRoomValidator, "riichi": RiichiRoomValidator, "sichuan": SichuanRoomValidator}
        casual_mode = options.get("local_mode") == "casual" or (
            options.get("round_timer") == 0 and options.get("step_timer") == 0
        )
        if casual_mode:
            # Casual local mode has no time limit and must never trigger timeout_auto_moqie.
            config["step_timer"] = 60
            config["round_timer"] = 600
        checked = validators[rule].model_validate(config)
        config.update(checked.model_dump(exclude_unset=True))
        if casual_mode:
            config["step_timer"] = 3600
            config["round_timer"] = 86400
        # Never force timeout_auto_moqie hosting on local Minecraft tables.
        try:
            from server.gamestate.public import timeout_hosting
            timeout_hosting.TIMEOUT_CUTS_BEFORE_AUTO_MOQIE = 999999
        except Exception:
            pass
        bot_names = {0: "麻雀罗伯特", 2: "牌效罗伯特", 3: "高性能罗伯特"}
        ids = []
        for index, seat in enumerate(seats):
            bot = seat.get("bot")
            if bot is not None and (type(bot) is not int or bot not in bot_names):
                raise ValueError("Unknown local bot type")
            ids.append(101 + index if bot is None else bot)
        if not any(uid > 10 for uid in ids):
            raise ValueError("At least one human seat is required")
        settings = {}
        for uid, identity, seat in zip(ids, identities, seats):
            if uid in bot_names:
                settings[uid] = {"username": bot_names[uid]}
                continue
            settings[uid] = {"username": seat["name"]}
            conn = SimpleNamespace(user_id=uid, Connect_id=identity, username=seat["name"],
                                   current_room_id="1", websocket=SeatTransport(identity, self))
            self.server.players[identity] = self.server.user_id_to_connection[uid] = conn
        config.update(room_id="1", room_type="custom", room_rule=rule,
                      player_list=ids, player_settings=settings)
        from server.gamestate.public.ai.pacing import configure_bot_pacing, normalize_bot_speed
        config["bot_speed"] = normalize_bot_speed(options.get("bot_speed", "fast"))
        self.server.room_manager.rooms["1"] = config
        game_id = str(uuid.uuid4())
        self.game = cls(self.server, config, GameCalculationService(), self.server.db_manager, game_id)
        configure_bot_pacing(self.game, config)
        self.gamestate_id_to_game_state[game_id] = self.game
        emit("started", game=game_id, seats=dict(zip(identities, ids)))
        # Native bot kinds may repeat. Player objects persist through wind changes.
        self.seats = {id(player): identity for player, identity in zip(self.game.player_list, identities)}
        self.game.shuffle_physical_seats = self.rotate_seats
        if rule == "sichuan":
            self.game._shuffle_players = lambda _rng: self.rotate_seats(self.game.player_list)
        self.task = asyncio.create_task(self.play(rule))
        self.game.game_task = self.task

    def rotate_seats(self, players):
        # Java submits the physical chairs in clockwise (decreasing chair index) order.
        offset = random.Random(self.game.master_seed).randrange(len(players))
        players[:] = players[offset:] + players[:offset]

    def sync_seating(self):
        order = tuple(self.seats[id(p)] for p in sorted(self.game.player_list, key=lambda p: p.player_index))
        if order != self.last_order:
            self.last_order = order
            emit("seating", players=order)

    async def play(self, rule):
        try:
            if rule == "riichi":
                await self.game.game_loop_riichi()
            elif rule == "sichuan":
                await self.game.game_loop_sichuan()
            else:
                await self.game.game_loop_chinese()
            emit("ended", game=self.game.gamestate_id)
        except Exception:
            logging.exception("Local match failed")
            emit("failed", message="Local rules loop failed; see server log")

    def unwatch(self, identity):
        old = self.observers.pop(identity, None)
        if old is not None:
            self.server.user_id_to_connection.pop(old.user_id, None)
            if old in self.game.realtime_spectators:
                self.game.realtime_spectators.remove(old)

    async def dispatch(self, command):
        op = command["op"]
        if op == "start":
            await self.start(command)
            return
        identity = str(uuid.UUID(command["player"]))
        if self.game.gamestate_id not in self.gamestate_id_to_game_state:
            raise ValueError("The match has ended")
        if op == "watch":
            if identity in self.server.players:
                raise ValueError("A seated player cannot spectate this table")
            target = self.server.players[str(uuid.UUID(command["target"]))].user_id
            self.unwatch(identity)
            uid = self.next_observer_id
            self.next_observer_id += 1
            spectator = SimpleNamespace(user_id=uid, host_user_id=target)
            self.observers[identity] = spectator
            self.server.user_id_to_connection[uid] = SimpleNamespace(user_id=uid, websocket=SeatTransport(identity, self))
            if not hasattr(self.game, "realtime_spectators"):
                self.game.realtime_spectators = []
            self.game.realtime_spectators.append(spectator)
            index = next(p.player_index for p in self.game.player_list if p.user_id == target)
            await self.game.send_realtime_spectator_snapshot(uid, index)
            return
        if op == "unwatch":
            self.unwatch(identity)
            return
        conn = self.server.players[identity]
        if op in ("relay", "disconnect"):
            sub = self.relays.pop(identity, None)
            if sub is not None:
                self.server.user_id_to_connection.pop(sub.user_id, None)
                if sub in self.game.realtime_spectators:
                    self.game.realtime_spectators.remove(sub)
            if op == "relay":
                if command.get("enabled") is True:
                    uid = self.next_observer_id
                    self.next_observer_id += 1
                    sub = SimpleNamespace(user_id=uid, host_user_id=conn.user_id)
                    self.relays[identity] = sub
                    self.server.user_id_to_connection[uid] = SimpleNamespace(
                        user_id=uid, websocket=SeatTransport(identity, self, event="relay"))
                    self.game.realtime_spectators.append(sub)
                    seat = next(p.player_index for p in self.game.player_list if p.user_id == conn.user_id)
                    await self.game.send_realtime_spectator_snapshot(uid, seat)
                return
        if op == "resume":
            await self.game.player_reconnect(conn.user_id)
        elif op == "disconnect":
            await self.game.player_disconnect(conn.user_id)
        elif op == "action":
            from server.gamestate.gamestate_router import handle_gamestate_message
            packet = command["packet"]
            if packet.get("type") == "cancel_timeout_auto_moqie" and packet.get("gamestate_id") == self.game.gamestate_id:
                from server.gamestate.public.timeout_hosting import clear_timeout_hosting, notify_timeout_hosting_state
                clear_timeout_hosting(self.game, conn.user_id)
                await notify_timeout_hosting_state(self.game, conn.user_id, False)
                return
            prefix = "gamestate/riichi/" if self.game.room_rule == "riichi" else "gamestate/GB/"
            allowed = {prefix + name for name in ("cut_tile", "send_action")}
            allowed.update({"gamestate/vote_start", "gamestate/vote_response", "gamestate/vote_resume"})
            if self.game.room_rule == "riichi":
                allowed.update({prefix + "riichi_cut", prefix + "set_ryuukyoku_tenpai"})
            if packet.get("gamestate_id") != self.game.gamestate_id or packet["type"] not in allowed:
                raise ValueError("Invalid match or action")
            await handle_gamestate_message(self.server, identity, packet, conn.websocket)
        else:
            raise ValueError("Unknown operation")


async def main():
    table = Table()
    try:
        while line := await asyncio.to_thread(sys.stdin.buffer.readline):
            command = None
            try:
                command = json.loads(line)
                if command["op"] == "close":
                    break
                await table.dispatch(command)
            except Exception as exc:
                logging.exception("Could not execute table command")
                if isinstance(command, dict) and command.get("op") == "start":
                    reason = str(exc)
                    if isinstance(exc, ModuleNotFoundError):
                        reason = (f"本地规则缺少 Python 模块 {exc.name}。请在运行 MC 服务的 Python 3.14 "
                                  "环境中安装 local-engine/requirements.txt 所列依赖。")
                    emit("failed", message=reason)
                    break
                owner = command.get("player") if isinstance(command, dict) else None
                emit("rejected", message=str(exc), **({"player": owner} if owner else {}))
    finally:
        if table.game:
            await table.cleanup_game_state_complete(table.game.gamestate_id)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("server_root", type=Path)
    args = parser.parse_args()
    sys.path.insert(0, str(args.server_root.resolve(strict=True)))
    asyncio.run(main())




