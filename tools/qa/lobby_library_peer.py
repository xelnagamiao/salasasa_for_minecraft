"""Seed a completed engine record and four live rank players in the private QA clone."""
import asyncio
import json
from copy import deepcopy
import sys
import time
import uuid
from contextlib import AsyncExitStack
from pathlib import Path

import psycopg2
import websockets


def record(value):
    if not isinstance(value, dict):
        return None
    if "game_round" in value and "game_title" in value:
        return value
    return next((found for item in value.values() if (found := record(item))), None)


def seed(stage, out, accounts):
    sys.path.insert(0,str(stage/"open_mahjong_server"))
    from server.local_config import Config
    from server.records.store import publish_table
    source=Path(__file__).resolve().parents[2]/".work/local-bots-beginner.jsonl"
    with source.open(encoding="utf8") as f:
        payload=next(rec for line in f if '"game_title"' in line and (rec:=record(json.loads(line))))
    title=payload["game_title"]
    game="SFM"+uuid.uuid4().hex[:10]
    profile=[]
    for i,account in enumerate(accounts[:4]):
        title[f"p{i}_name"]=account["name"]
        title[f"p{i}_uid"]=account["id"]
        profile.append(dict(username=account["name"],user_id=account["id"],rank=i+1,score=0,original_player_index=i))
    cfg=Config()
    if cfg.host!="127.0.0.1" or cfg.user!="mc_test":
        raise RuntimeError("Refusing to seed a non-test database")
    with psycopg2.connect(host=cfg.host,user=cfg.user,password=cfg.password,port=cfg.port,dbname=cfg.database) as db:
        with db.cursor() as cur:
            cur.execute("SHOW data_directory")
            if Path(cur.fetchone()[0]).resolve()!=out.resolve()/"pg":
                raise RuntimeError("Refusing to seed outside this run's cloned PostgreSQL directory")
            # Two metadata fixtures exercise read-only list rows. Only the genuine Guobiao
            # record is opened and played; unsupported rules deliberately have no game frames.
            for rule, sub in (("guobiao","guobiao/standard"), ("changsha","changsha/classic_double_bird"), ("hongkong","hongkong/standard")):
                record_id = game + {"guobiao":"", "changsha":"CS", "hongkong":"HK"}[rule]
                body = deepcopy(payload) if rule == "guobiao" else {"game_title":dict(title),"game_round":{}}
                body["game_title"].update(rule=rule,sub_rule=sub)
                publish_table(cur,record_id,body,profile)
                for p in profile:
                    cur.execute("INSERT INTO game_player_records(game_id,user_id,username,score,rank,rule,sub_rule,match_type) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)",
                                (record_id,p["user_id"],p["username"],p["score"],p["rank"],rule,sub,"dongfeng"))
    (out/"record-id").write_text(game)


async def send(ws,kind,**fields):
    await ws.send(json.dumps(dict(type=kind,**fields)))


async def peers(stage,out,port,accounts):
    seed(stage,out,accounts)
    async with AsyncExitStack() as pool:
        sockets=[]
        for identity in accounts[1:5]:
            ws=await pool.enter_async_context(websockets.connect(f"ws://127.0.0.1:{port}/game/{uuid.uuid4()}",proxy=None,max_size=8_388_608))
            await send(ws,"send_release_version",release_version=39,version_declaration="Salasasa Unity (loopback QA)")
            await send(ws,"login",username=identity["name"],password=identity["password"],login_type="account",is_tourist=False)
            async with asyncio.timeout(35):
                async for raw in ws:
                    msg=json.loads(raw)
                    if msg.get("type")=="login" and msg.get("success"):
                        break
                    if msg.get("success") is False:raise RuntimeError(msg.get("message","login failed"))
            sockets.append(ws)
        async def play(ws,marker):
            async for raw in ws:
                p=json.loads(raw); typ=p.get("type","")
                if typ.endswith("/game_start") and "game_info" in p:
                    gid=p["game_info"]["gamestate_id"]
                    if not (out/marker).exists():(out/marker).write_text(gid)
                if typ=="match/join_queue_done" and not p["success"]:raise RuntimeError(p["message"])
                if (out/"stop").exists():break
        tasks=[asyncio.create_task(play(ws,"live-id")) for ws in sockets]
        extra=False
        try:
            for ws in sockets: await send(ws,"match/join_queue",queue_type="beginner_dongfeng",match_request_id=str(uuid.uuid4()))
            deadline=time.monotonic()+600
            while not (out/"done").exists() and not (out/"stop").exists():
                if not extra and (out/"want-match").is_file():
                    extra=True
                    reserve=json.loads((stage/"protocol-users.json").read_text())
                    for identity in reserve[:3]:
                        ws=await pool.enter_async_context(websockets.connect(f"ws://127.0.0.1:{port}/game/{uuid.uuid4()}",proxy=None,max_size=8_388_608))
                        await send(ws,"send_release_version",release_version=39,version_declaration="Salasasa Unity (loopback QA)")
                        await send(ws,"login",username=identity["name"],password=identity["password"],login_type="account",is_tourist=False)
                        async with asyncio.timeout(35):
                            async for raw in ws:
                                msg=json.loads(raw)
                                if msg.get("type")=="login" and msg.get("success"):break
                                if msg.get("success") is False:raise RuntimeError(msg.get("message","login failed"))
                        tasks.append(asyncio.create_task(play(ws,"ranked-game-id")))
                        await send(ws,"match/join_queue",queue_type="beginner_banzhuang",match_request_id=str(uuid.uuid4()))
                for task in tasks:
                    if task.done():task.result()
                if time.monotonic()>deadline:raise TimeoutError("lobby capture was not completed")
                await asyncio.sleep(.3)
        finally:
            for task in tasks:task.cancel()
            await asyncio.gather(*tasks,return_exceptions=True)


if __name__=="__main__":
    st,out,port=sys.argv[1:]
    stage=Path(st);out=Path(out)
    asyncio.run(peers(stage,out,int(port),json.loads((stage/"capture-users.json").read_text())))
