"""Select short, seat-private scenarios from verify_match.py JSONL traces for Minecraft playback."""
import argparse
import hashlib
import json
from pathlib import Path


ACTION_NAMES = {
    "cut": "cut",
    "peng": "pung",
    "gang": "kong",
    "buhua": "flower",
    "angang": "concealed-kong",
    "jiagang": "added-kong",
    "deal_gang_tile": "kong-draw",
    "deal_tile": "draw",
    "deal_buhua_tile": "flower-draw",
}


def classify(packet):
    kind = packet["type"].rsplit("/", 1)[-1]
    hand = packet.get("ask_hand_action_info", {})
    if "xueliu_exchange_three" in hand.get("action_list", []):
        return "exchange-choices", hand["player_index"]
    if "dingque" in hand.get("action_list", []):
        return "void-choices", hand["player_index"]
    if "xueliu_exchange" in hand:
        exchange = hand["xueliu_exchange"]
        if exchange.get("outgoing_tiles"):
            return ("exchange-motion" if exchange.get("direction") else "exchange-dice"), hand["player_index"]
    if kind == "dingque_done":
        return "void-reveal", None
    if kind == "declare_riichi":
        return "wait-preview", packet.get("refresh_player_tag_list_info", {}).get("riichi_declared_player_index")
    if kind == "riichi_accepted":
        return "riichi-stick", packet.get("refresh_player_tag_list_info", {}).get("riichi_accepted_player_index")
    if kind == "show_result":
        result = packet["show_result_info"]
        if result.get("round_continues"):
            return "blood-win", result.get("win_player_index")
        if result.get("liuju_step") == "chajiao":
            return "check-tenpai", None
        winner = result.get("hepai_player_index")
        return ("draw-result" if winner is None else "win-result"), winner
    if kind == "game_end":
        return "final-scores", None
    if kind == "update_dora":
        return "kan-dora", None
    if kind == "ask_other_action" and packet.get("ask_other_action_info", {}).get("action_list"):
        return "claim-choices", None
    action = packet.get("do_action_info", {})
    if action.get("is_claim"):
        return None, None
    for value in action.get("action_list", []):
        if value.startswith("chi_"):
            return "chow", action.get("action_player")
        if value in ACTION_NAMES:
            return ACTION_NAMES[value], action.get("action_player")
    return None, None


def extract(trace, only):
    packets_by_recipient = {}
    found = {}
    digest = hashlib.sha256(trace.read_bytes()).hexdigest()
    with trace.open(encoding="utf8") as source:
        for line in source:
            event = json.loads(line)
            if "packet" not in event:
                continue
            packet = event["packet"]
            stack = packets_by_recipient.setdefault(event["player"], [])
            if "game_info" in packet and "players_info" in packet["game_info"]:
                stack.clear()
            if not stack and "game_info" not in packet:
                continue
            slug, actor = classify(packet)
            if slug and stack:
                info = stack[0]["game_info"]
                rule = {"riichi": "riichi", "guobiao": "gb", "sichuan": "sc"}.get(info.get("room_rule"))
                if rule is None:
                    raise ValueError("Unsupported trace rule: " + str(info.get("room_rule")))
                if rule == "sc" and info.get("sub_rule") == "sichuan/xuezhan_exchange":
                    rule = "scx"
                viewer = info.get("view_player_index")
                if viewer is None:
                    viewer = next((s["player_index"] for s in info["players_info"] if s.get("hand_tiles")), None)
                key = rule + "-" + slug
                if key not in found and (not only or key in only) and (actor is None or viewer == actor):
                    scene = dict(scene=key, trace_sha256=digest, before=stack.copy(), action=packet)
                    if slug == "wait-preview":
                        candidates = stack[-1].get("ask_hand_action_info", {}).get("riichi_candidate_cuts")
                        if info.get("tips") and candidates:
                            scene["hoverDiscard"] = int(next(iter(candidates)))
                        else:
                            stack.append(packet)
                            continue
                    found[key] = scene
            stack.append(packet)
    return found


def extract_wind_change(trace):
    order = None
    snapshots = {4: {}, 5: {}}
    for line in trace.read_text(encoding="utf8").splitlines():
        event = json.loads(line)
        if event.get("event") == "seating":
            order = event["players"]
        if event.get("event") != "packet":
            continue
        packet = event["packet"]
        if not packet.get("type", "").endswith("/game_start"):
            continue
        info = packet["game_info"]
        hand = info["current_round"]
        if info["room_rule"] != "guobiao" or hand not in snapshots:
            continue
        own = [p for p in info["players_info"] if p.get("hand_tiles")]
        if len(own) != 1 or not own[0]["username"].startswith("MC"):
            raise ValueError("Expected a private snapshot from verify_match")
        snapshots[hand][event["player"]] = (int(own[0]["username"][2:]), packet, order)
    rounds = []
    for hand, records in snapshots.items():
        if len(records) != 4:
            raise ValueError("Expected all four views of round " + str(hand))
        order = next(iter(records.values()))[2]
        winds = [records[user][0] for user in order]
        views = {str(index): packet for index,packet,_ in records.values()}
        rounds.append(dict(round=hand, order=winds, snapshots=views))
    before, after = (r["order"] for r in rounds)
    if any(before[i:] + before[:i] == after for i in range(4)):
        raise ValueError("No physical seat exchange across this boundary")
    return dict(trace_sha256=hashlib.sha256(trace.read_bytes()).hexdigest(), rounds=rounds)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("traces", type=Path, nargs="+")
    parser.add_argument("--only", nargs="+")
    parser.add_argument("--wind-change", action="store_true", help="Extract national-standard 4→5 round seating events for four_clients.py")
    args = parser.parse_args()
    if args.wind_change:
        if len(args.traces) != 1 or args.only:
            parser.error("Supply one eight-round GB trace for --wind-change")
        args.output.write_text(json.dumps(extract_wind_change(args.traces[0]), ensure_ascii=False), encoding="utf8")
        raise SystemExit(0)
    scenes = {}
    for path in args.traces:
        for name, scene in extract(path, args.only).items():
            scenes.setdefault(name, scene)
    if args.only:
        missing = set(args.only) - set(scenes)
        if missing:
            parser.error("Missing recorded actions: " + str(missing))
    args.output.write_text(json.dumps(list(scenes.values()), ensure_ascii=False), encoding="utf8")
    print(" ".join(scenes))
