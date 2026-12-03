"""Provision one synthetic identity on the normal loopback service and verify a local watch ticket."""
import argparse
import asyncio
import json
import secrets
import uuid
from pathlib import Path

import httpx
import websockets


async def check(path):
    creating = not path.is_file()
    if creating:
        path.parent.mkdir(parents=True, exist_ok=True)
        identity = {"name": "MCQA" + secrets.token_hex(3), "password": "Mc_" + secrets.token_urlsafe(13)}
    else:
        identity = json.loads(path.read_text(encoding="utf8"))
    endpoint = "ws://localhost:8081/game/" + str(uuid.uuid4())
    async with websockets.connect(endpoint, proxy=None) as ws:
        async def send(**packet):
            await ws.send(json.dumps(packet))

        async def reply(*types):
            async with asyncio.timeout(12):
                while True:
                    packet = json.loads(await ws.recv())
                    if packet["type"] in types:
                        return packet

        await send(type="send_release_version", release_version=39, version_declaration="Salasasa for Minecraft (QA)")
        name, password = identity["name"], identity["password"]
        if creating:
            await send(type="register", username=name, email=name+"@example.invalid", password=password, confirm_password=password)
        else:
            await send(type="login", login_type="account", is_tourist=False, username=name, password=password)
        auth = await reply("login", "register", "tips")
        if not auth.get("success") or "login_info" not in auth:
            raise RuntimeError(auth.get("message", "Local QA account authentication failed"))
        uid = int(auth["login_info"]["user_id"])
        if creating:
            identity["user_id"] = uid
            with path.open("x", encoding="utf8") as out:
                json.dump(identity, out)
        elif identity["user_id"] != uid:
            raise RuntimeError("Local QA identity changed")

        challenge = uuid.uuid4().hex
        await send(type="friend/minecraft_local_ticket", challenge=challenge)
        issued = await reply("friend/minecraft_local_ticket", "tips")
        assert issued.get("success") and issued.get("challenge") == challenge, issued.get("message", "Ticket denied")
        proof = dict(challenge=challenge, ticket=issued["ticket"])
        async with httpx.AsyncClient(base_url="http://localhost:8081", trust_env=False, timeout=6) as http:
            accepted = await http.post("/game/local-watch-ticket", json=proof)
            repeated = await http.post("/game/local-watch-ticket", json=proof)
            assert (accepted.status_code, accepted.json()["verified"]) == (200, True)
            assert (repeated.status_code, repeated.json()["verified"]) == (403, False)
        unknown_game = str(uuid.uuid4())
        await send(type="friend/minecraft_publish", gamestate_id=unknown_game, enabled=True)
        denied = await reply("friend/minecraft_publish")
        assert denied.get("success") is False and denied.get("message") == "对局已变更"
        await send(type="friend/minecraft_watch", target_user_id=uid, gamestate_id=unknown_game)
        denied = await reply("friend/minecraft_watch")
        assert denied.get("success") is False and denied.get("message") == "无效的观战目标"
        for rule, suffix in (("guobiao", "GB"), ("riichi", "Riichi")):
            room_name = "MCQA-" + suffix + "-" + secrets.token_hex(2)
            await send(type=f"room/create_{suffix}_room", roomname=room_name, gameround=1,
                       password=secrets.token_hex(5), roundTimerValue=20, stepTimerValue=5,
                       tips=False, open_cuohe=False, sub_rule=rule+"/standard", show_moqie_hint=True)
            created = await reply("room/create_room_done", "tips", "error_message")
            assert created.get("success") and "room_info" in created, created.get("message")
            room = created["room_info"]
            room_id = room["room_id"]
            try:
                assert room["room_rule"] == rule and room["show_moqie_hint"] is True
            finally:
                await send(type="room/leave_room", room_id=room_id)
                left = await reply("room/leave_room_done")
                assert left.get("success"), "Could not leave temporary QA room"
            await send(type="room/get_room_list", show_tip=False)
            listed = await reply("room/get_room_list")
            assert all(str(r["room_id"]) != str(room_id) for r in listed["room_list"])
    print("PASS single normal-local QA identity, local WS ticket, HTTP redemption, replay rejected")
    print("PASS publication and self-watch denied outside a game; Guobiao and riichi origin hint retained; rooms cleared")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("identity", type=Path, help="Private synthetic QA identity file in an ignored workspace")
    asyncio.run(check(parser.parse_args().identity))
