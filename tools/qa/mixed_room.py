"""Exercise the two MC seat grants and standard platform clients on a disposable loopback service."""
import argparse
import asyncio
from contextlib import AsyncExitStack
import json
import secrets
import uuid
from pathlib import Path

import httpx
import websockets


async def send(ws, kind, **fields):
    await ws.send(json.dumps(dict(type=kind, **fields)))


async def reply(ws, predicate):
    async with asyncio.timeout(15):
        async for raw in ws:
            packet = json.loads(raw)
            if predicate(packet):
                return packet
            if packet.get("success") is False:
                raise RuntimeError(f"{packet.get('type')}: {packet.get('message')}")
    raise RuntimeError("Socket closed")


async def exercise(port, accounts):
    if port == 8081:
        raise ValueError("Use a disposable API port for generated test players")
    async with AsyncExitStack() as stack:
        http = await stack.enter_async_context(httpx.AsyncClient(base_url=f"http://127.0.0.1:{port}", trust_env=False))
        table, key = uuid.uuid4().hex, secrets.token_urlsafe(32)
        async def rpc(op, **body):
            response = await http.post("/game/minecraft-table", json=dict(table=table, key=key, op=op, **body))
            return response.json()
        players, ids, leases = [], [], []
        for index in range(5):
            ws = await stack.enter_async_context(websockets.connect(f"ws://127.0.0.1:{port}/game/{uuid.uuid4()}", proxy=None))
            players.append(ws)
            await send(ws, "send_release_version", release_version=39,
                       version_declaration="Salasasa for Minecraft (QA)" if index<2 else "Salasasa Unity (QA)")
            identity = accounts[index]
            await send(ws, "login", username=identity["name"], password=identity["password"], login_type="account", is_tourist=False)
            auth = await reply(ws, lambda j: "login_info" in j)
            ids.append(auth["login_info"]["user_id"])
        for ws in players[:2]:
            challenge = uuid.uuid4().hex
            await send(ws, "room/minecraft_bind", table=table, challenge=challenge)
            proof = await reply(ws, lambda j: j.get("type")=="room/minecraft_bind")
            bound = await rpc("bind", challenge=challenge, ticket=proof["ticket"])
            assert bound["ok"], bound
            assert not (await rpc("bind", challenge=challenge, ticket=proof["ticket"]))["ok"]
            leases.append(bound["lease"])
        cfg = dict(type="room/create_GB_room", sub_rule="guobiao/standard", roomname="MC test "+uuid.uuid4().hex[:8],
                   gameround=1, password="", roundTimerValue=20, stepTimerValue=5, tips=True, open_cuohe=False)
        publication = dict(owner=leases[0], config=cfg, seats=[leases[0], None, leases[1], None])
        assert not (await rpc("handoff", **{**publication,"seats":[leases[0],None,leases[0],None]}))["ok"]
        published = await rpc("handoff", **publication)
        assert published.get("ok") and published.get("handed_off"), published
        rid = published["room_id"]
        instance = published["instance_id"]
        assert await rpc("handoff", **publication) == published

        async def room_state(ws, predicate):
            return (await reply(ws, lambda j: j.get("room_info", {}).get("instance_id") == instance
                                and predicate(j["room_info"])))["room_info"]

        for ws in players[:2]:
            room = await room_state(ws, lambda r: len(r["player_list"]) == 2)
            assert room["seat_list"] == [ids[0], -1, ids[1], -1]
            assert room["room_type"] == "custom" and room["host_user_id"] == ids[0]
            assert not {"minecraft_table", "minecraft_host"} & room.keys()
        await send(players[2], "room/get_room_list", show_tip=False)
        listed = await reply(players[2], lambda j:"room_list" in j)
        room = next(r for r in listed["room_list"] if r["room_id"]==rid)
        assert room["player_list"] == ids[:2]
        await send(players[0], "room/leave_room", room_id=rid)
        await reply(players[0],lambda j:j.get("type")=="room/leave_room_done")
        successor = await room_state(players[1], lambda r: r["host_user_id"] == ids[1])
        assert successor["seat_list"] == [-1, -1, ids[1], -1]
        await send(players[0], "room/join_room", room_id=rid, password="")
        await reply(players[0],lambda j:j.get("type")=="room/join_room_done")
        await send(players[2],"room/join_room",room_id=rid,password="")
        await reply(players[2],lambda j:j.get("type")=="room/join_room_done")
        for ws in players[3:]:
            await send(ws,"room/join_room",room_id=rid,password="")
        result = await asyncio.gather(*(reply(w,lambda j:j.get("type")=="room/join_room_done" or j.get("success") is False)
                                       for w in players[3:]))
        assert sum(bool(r.get("success")) for r in result)==1
        winning = 3 if result[0].get("success") else 4
        four = await room_state(players[1], lambda r: len(r["player_list"]) == 4)
        assert set(four["seat_list"]) == {ids[i] for i in (0,1,2,winning)}
        for i in (0,2,winning):
            await send(players[i],"room/set_ready",room_id=rid,ready=True)
        await reply(players[1],lambda j:len(j.get("room_info",{}).get("ready_list",[]))==3)
        await send(players[1],"room/start_game",room_id=rid)
        await reply(players[0],lambda j:"game_info" in j)
        print("PASS: single-use grants, idempotent handoff, standard room listing and host succession,"
              " normal join/ready/start, and last-seat race")


if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--port", required=True, type=int)
    parser.add_argument("--identities", required=True, type=Path)
    args=parser.parse_args()
    asyncio.run(exercise(args.port,json.loads(args.identities.read_text(encoding="utf-8"))))
