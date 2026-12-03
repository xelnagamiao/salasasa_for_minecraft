"""Exercise the two installed routes against a private loopback Salasasa test service."""
import asyncio
import json
import secrets
import sys
import uuid
import httpx
import websockets


async def verify(port):
    root = f"127.0.0.1:{int(port)}"
    ws_url = f"ws://{root}/game/{uuid.uuid4()}"
    kind = "friend/minecraft_local_ticket"
    async with httpx.AsyncClient(base_url="http://"+root, trust_env=False) as http:
        async with websockets.connect(ws_url, proxy=None) as ws:
            async def write(**message):
                await ws.send(json.dumps(message))

            async def reply(types):
                async with asyncio.timeout(12):
                    while True:
                        packet = json.loads(await ws.recv())
                        if packet["type"] in types:
                            return packet

            await write(type="send_release_version",release_version=39,version_declaration="Salasasa for Minecraft test")
            await write(type=kind, challenge=uuid.uuid4().hex)
            assert not (await reply({kind,"tips"}))["success"], "Anonymous watcher was accepted"
            user = "MC" + secrets.token_hex(4)
            password = "Mc_"+secrets.token_urlsafe(14)
            await write(type="register",username=user,email=user+"@example.invalid",password=password,confirm_password=password)
            registered = await reply({"login","register","tips"})
            assert registered["success"] and registered.get("login_info"), registered.get("message")
            challenge = uuid.uuid4().hex
            async def issue():
                await write(type=kind,challenge=challenge)
                response = await reply({kind})
                assert response["success"]
                return response["ticket"]
            async def consume(challenge, token):
                r = await http.post("/game/local-watch-ticket",json={"challenge":challenge,"ticket":token})
                return (r.status_code,r.json()["verified"])
            token = await issue()
            assert await consume(uuid.uuid4().hex,token) == (403,False), "Wrong challenge accepted"
            assert await consume(challenge,token) == (200,True)
            assert await consume(challenge,token) == (403,False), "Replayed ticket accepted"
            token = await issue()
        await asyncio.sleep(0.5)
        assert await consume(challenge,token) == (403,False), "Disconnected account accepted"
    print("PASS real local registration, anonymous denial, bound ticket, single consumption, replay denial, logout denial")


if __name__ == "__main__":
    asyncio.run(verify(sys.argv[1]))
