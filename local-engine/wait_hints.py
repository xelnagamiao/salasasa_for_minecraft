"""Compute a seated player's wait preview from their own visible tiles."""
import json
import sys
from pathlib import Path


def face(tile):
    return {105: 15, 205: 25, 305: 35}.get(tile, tile)


def meld_code(mask):
    tiles = sorted(face(t) for t in mask[1::2])
    if len(tiles) == 4:
        return ("G" if 2 in mask[::2] else "g") + str(tiles[1])
    if tiles[0] == tiles[-1]:
        return "k" + str(tiles[0])
    return "s" + str(tiles[1])


def hints(calc, request):
    hand = request["hand"]
    if any(t < 11 or 51 <= t <= 58 for t in hand):
        return {}
    masks = request["melds"]
    melds = [meld_code(m) for m in masks]
    gb = request["rule"] == "GB"
    sichuan = request["rule"] == "sichuan"
    dingque = request.get("dingque", 0)
    owned_tiles = request.get("config", {}).get("tenpai_owned_tiles") == "all"
    waits = calc.Sichuan_tingpai_check if sichuan else calc.GB_tingpai_check if gb else calc.Riichi_tingpai_check
    result = {}
    for discard in sorted(set(hand)) if len(hand) % 3 == 2 else [0]:
        rest = hand.copy()
        if discard:
            rest.remove(discard)
        winning = sorted(waits(rest, melds))
        if not (gb or sichuan) and owned_tiles:
            owned = [face(t) for t in rest] + [face(t) for m in masks for t in m[1::2]]
            winning = [t for t in winning if owned.count(t) < 4]
        rows = []
        for tile in winning:
            row = {"tile": tile}
            if not request["fan"]:
                rows.append(row)
                continue
            if sichuan:
                suits = {t // 10 for t in rest + [tile]} | {int(m[1:]) // 10 for m in melds}
                if dingque in suits or len(suits) > 2:
                    row["reason"] = "clear_suit"
                else:
                    fan, names = calc.Sichuan_hepai_check(rest + [tile], melds, [], tile, dingque)
                    self_fan = fan
                    if names and request.get("sub_rule") == "sichuan/xuezhan_exchange":
                        from server.game_calculation.sichuan.sbr_exchange import add_opening_fans
                        self_fan, _ = add_opening_fans(fan, names, ["自摸"])
                    if not names or max(fan, self_fan) < request["minimum"]:
                        row["reason"] = "below_minimum"
                    else:
                        row.update(ron=fan if fan >= request["minimum"] else 0,
                                   tsumo=self_fan if self_fan >= request["minimum"] else 0)
                        if fan < request["minimum"]:
                            row["only"] = "tsumo"
            elif gb:
                wind = "东南西北"
                ways = ["场风" + wind[request["roundWind"]], "自风" + wind[request["seatWind"]]]
                if len(winning) == 1:
                    ways.append("和单张")
                ways += ["花牌"] * request["flowers"]
                for mode, label in (("ron", "点和"), ("tsumo", "自摸")):
                    if request["config"].get("jinluo_mode"):
                        from server.game_calculation.guobiao_jinluo import is_allowed, DEFAULT_WEATHER
                        results = calc.GB_hepai_decompose(rest + [tile], melds, ways + [label], tile)
                        row[mode] = next((item["score"] for item in results if is_allowed(
                            (item["score"], item["fan_list"]), rest + [tile], melds,
                            request["config"].get("jinluo_weather", DEFAULT_WEATHER),
                            seat_wind=41+request["seatWind"], round_wind=41+request["roundWind"])), 0)
                    else:
                        score, _ = calc.GB_hepai_check(rest + [tile], melds, ways + [label], tile)
                        row[mode] = score if score - request["flowers"] >= request["minimum"] else 0
                if not (row["ron"] or row["tsumo"]):
                    row["reason"] = "jinluo" if request["config"].get("jinluo_mode") else "below_minimum"
                elif not row["ron"] or not row["tsumo"]:
                    row["only"] = "ron" if row["ron"] else "tsumo"
            else:
                from server.game_calculation.riichi.win_requirements import meets_win_requirements
                has_yaku = False
                ctx = dict(request["config"], player_wind=request["seatWind"], hepai_limit=request["minimum"],
                           round_wind=request["roundWind"], dora_indicators=request["dora"],
                           is_riichi=request["riichi"])
                for mode, label in (("ron", "点和"), ("tsumo", "自摸")):
                    score = calc.Riichi_hepai_check(rest + [tile], melds, [label], tile,
                                                   dict(ctx, is_tsumo=mode == "tsumo"), masks)
                    allowed = meets_win_requirements(score, request["minimum"], ctx.get("minimum_win_score", 0))
                    row[mode] = int(score.get("han", 0) or 0) if allowed else 0
                    has_yaku |= score.get("is_valid", False) and not score.get("no_yaku", False)
                if not (row["ron"] or row["tsumo"]):
                    row["reason"] = "below_minimum" if has_yaku else "no_yaku"
                elif not row["ron"] or not row["tsumo"]:
                    row["only"] = "ron" if row["ron"] else "tsumo"
            rows.append(row)
        result[str(discard)] = rows
    return result


if __name__ == "__main__":
    sys.path.insert(0, str(Path(sys.argv[1]).resolve(strict=True)))
    output, sys.stdout = sys.stdout, sys.stderr
    from server.game_calculation.game_calculation_service import GameCalculationService
    calculator = GameCalculationService()
    for line in sys.stdin.buffer:
        request = json.loads(line)
        response = {"event": "hints", "request": request["request"]}
        try:
            response["waits"] = hints(calculator, request)
        except (ValueError, TypeError, KeyError, IndexError) as error:
            response["error"] = str(error)
        print(json.dumps(response, ensure_ascii=True), file=output, flush=True)
