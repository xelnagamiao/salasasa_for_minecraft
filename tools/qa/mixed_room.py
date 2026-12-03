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
        assert not (await rpc("publish", **{**publication,"seats":[leases[0],None,leases[0],None]}))["ok"]
        published = await rpc("publish", **publication)
        assert published.get("ok") and published.get("room_id"), published
        rid = published["room_id"]
        assert [s and s["uid"] for s in published["seats"]]==[ids[0],None,ids[1],None]
        assert (await rpc("publish", **publication))["instance_id"]==published["instance_id"]
        await send(players[2], "room/get_room_list", show_tip=False)
        listed = await reply(players[2], lambda j:"room_list" in j)
        room = next(r for r in listed["room_list"] if r["room_id"]==rid)
        assert room["player_list"] == [ids[0],ids[1]] and room["minecraft_table"]
        async def move(i, source, target, revision, expected=True, instance=None):
            await send(players[i], "room/minecraft_move_seat", room_id=rid,
                       instance_id=instance or published["instance_id"], source_seat=source,
                       target_seat=target, roster_revision=revision)
            if expected:
                await reply(players[i], lambda j: j.get("room_info", {}).get("roster_revision") == revision + 1)
            else:
                await reply(players[i], lambda j: j.get("success") is False)
            return await rpc("status")
        rev=published["roster_revision"]
        await send(players[1],"room/set_ready",room_id=rid,ready=True,roster_revision=rev)
        await reply(players[0],lambda j:ids[1] in j.get("room_info",{}).get("ready_list",[]))
        await move(1,2,0,rev,False)  # occupied
        await move(1,0,1,rev,False)  # another player's source
        await move(1,2,1,rev,False,uuid.uuid4().hex)  # recycled room number
        changed=await move(1,2,1,rev)
        assert [s and s["uid"] for s in changed["seats"]] == [ids[0],ids[1],None,None]
        assert not any(s["ready"] for s in changed["seats"] if s)
        await send(players[1],"room/set_ready",room_id=rid,ready=True,roster_revision=rev)
        await reply(players[1],lambda j:j.get("success") is False)
        assert (await move(0,0,1,rev,False))["roster_revision"] == rev+1
        swapped=await move(0,0,1,rev+1)
        assert [s and s["uid"] for s in swapped["seats"]] == [ids[1],ids[0],None,None]
        await move(0,0,1,rev+2)
        await move(1,1,2,rev+3)
        assert (await rpc("transfer", lease=leases[0],target=ids[1]))["owner"]==ids[1]
        assert not (await rpc("transfer", lease=leases[0],target=ids[0]))["ok"]
        assert (await rpc("leave",lease=leases[0]))["seats"][0] is None
        assert (await rpc("join",lease=leases[0],seat=0))["seats"][0]["uid"]==ids[0]
        await send(players[2],"room/join_room",room_id=rid,password="")
        await reply(players[2],lambda j:j.get("type")=="room/join_room_done")
        for ws in players[3:]:
            await send(ws,"room/join_room",room_id=rid,password="")
        result = await asyncio.gather(*(reply(w,lambda j:j.get("type")=="room/join_room_done" or j.get("success") is False)
                                       for w in players[3:]))
        assert sum(bool(r.get("success")) for r in result)==1
        four = await rpc("status")
        assert all(four["seats"])
        winning = 3 if result[0].get("success") else 4
        for i in (0,2,winning):
            await send(players[i],"room/set_ready",room_id=rid,ready=True)
        await reply(players[1],lambda j:len(j.get("room_info",{}).get("ready_list",[]))==3)
        await send(players[1],"room/start_game",room_id=rid)
        await reply(players[0],lambda j:"game_info" in j)
        active=await rpc("status")
        assert active["playing"] and set(active["winds"])=={ids[i] for i in (0,1,2,winning)}
        assert (await move(1,0,2,active["roster_revision"],False))["playing"]
        assert "hand_tiles" not in json.dumps(active)
        assert not (await rpc("leave",lease=leases[0]))["ok"]
        print("PASS: grants, publication, seat movement and host swap, revision and ready invalidation,"
              " transfer, reseating, last-seat race, active seat lock, four-player start and private hands")


if __name__ == "__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--port", required=True, type=int)
    parser.add_argument("--identities", required=True, type=Path)
    args=parser.parse_args()
    asyncio.run(exercise(args.port,json.loads(args.identities.read_text(encoding="utf-8"))))
