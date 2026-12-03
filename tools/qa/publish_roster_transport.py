"""Publish an offline searchable index of native multi-client transport results."""
import argparse
import base64
from collections import Counter
import hashlib
from html import escape
from io import BytesIO
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


def write_receipt(args):
    directory=args.source.resolve(strict=True)
    dest=args.output.resolve()
    dest.mkdir(parents=True,exist_ok=True)
    rows=[json.loads(f.read_text(encoding="utf8")) for f in sorted((directory/"receipts").glob("*.json"))]
    expected_rosters={n for n in range(256) if any((n >> (2*s) & 3)==0 for s in range(4))}
    assert {r["roster"] for r in rows}==expected_rosters and len(rows)==len(expected_rosters)
    assert len({r["game"] for r in rows})==len(rows) and len({r["productionSHA256"] for r in rows})==1
    assert Counter(r["humans"] for r in rows)=={1:108,2:54,3:12,4:1}
    names={-1:"真人",0:"麻雀罗伯特",2:"牌效罗伯特",3:"高性能罗伯特"}
    winds="东南西北"
    font=ImageFont.truetype(args.font,16)
    canvas=Image.new("RGB",(960,600),(22,30,35))
    draw=ImageDraw.Draw(canvas)
    representatives=set()
    cards=[]
    private_count=0
    first_click_count=0
    for row in rows:
        n=row["roster"]
        for r in row["clients"]:
            assert r["privateHandMask"]==1 << r["view"] and r["nativeClickCommitTick"]==r["nativeClickRequestTick"]+1
            first_cut=row["firstCuts"][str(r["view"])]
            first_click_count+=int(first_cut["tick"]==r["nativeClickCommitTick"] and first_cut["tile"]==r["nativeClickedTile"])
        private_count+=len(row["clients"])
        assert set(row["firstCuts"])==set("0123")
        case_path=directory/row["batch"]/row["rawFolder"]
        assert len(row["nativeFrames"]) == row["humans"]
        for peer, expected_hash in enumerate(row["nativeFrames"]):
            original = case_path / f"confirmed-first-circuit-{peer}.png"
            assert hashlib.sha256(original.read_bytes()).hexdigest() == expected_hash
            with Image.open(original) as native:
                native.verify()
        path=case_path/"confirmed-first-circuit-0.png"
        roles=[names[k] for k in row["kinds"]]
        legend=" / ".join(roles)
        with Image.open(path) as raw:
            frame=raw.convert("RGB")
        count=row["humans"]
        if count not in representatives:
            representatives.add(count)
            small=frame.copy()
            small.thumbnail((472,260))
            x=(count-1)%2*480
            y=(count-1)//2*300
            canvas.paste(small,(x+(480-small.width)//2,y))
            draw.text((x+8,y+262),f"{count} 真人 / {4-count} 机器人　编号 {n:03}",font=font,fill="white")
        frame.thumbnail((640,360))
        image=BytesIO()
        frame.save(image,format="WEBP",quality=74,method=4)
        embedded=base64.b64encode(image.getvalue()).decode("ascii")
        facts="　".join(f"{winds[i]} {tile['tile']}（序号 {tile['tick']}）" for i in range(4)
                      for tile in [row["firstCuts"][str(i)]])
        seats="、".join(winds[client["view"]] for client in row["clients"])
        cards.append(f'<article data-count="{count}"><h2>#{n:03}　{escape(legend)}</h2>'
                     f'<img loading="lazy" alt="第{n}桌首圈原生画面" src="data:image/webp;base64,{embedded}">'
                     f'<p>独立 MC 客户端所在风位　{seats}</p><p>首弃牌 ID 与服务端序号　{facts}</p>'
                     f'<p class="uuid">{row["game"]}</p></article>')
    assert private_count==256 and representatives=={1,2,3,4}
    prefix=args.release+"-ordered-transport"
    captures=prefix+".jpg"
    canvas.save(dest/captures,quality=87,optimize=True)
    report=dict(result="PASS",release=args.release,productionSHA256=rows[0]["productionSHA256"],
                fixtureSHA256s=sorted({r["fixtureSHA256"] for r in rows}),orderedRosters=175,uniqueGames=175,
                serverConfirmedFirstDiscards=700,independentClientReceipts=private_count,privateHands=private_count,
                acknowledgedNativeClicks=private_count,gameBatches=len({r["batch"] for r in rows}),rostersByHumans={1:108,2:54,3:12,4:1},
                humanFirstDiscardsConfirmedByNativeClick=first_click_count,
                conditions="Guobiao beginner, seed 2. Instant speed for rooms with bots; four-human rooms have no robot speed control. Each batch has one loopback-only integrated Fabric server and 1–4 external graphical Fabric clients over TCP.",
                firstCuts="Per seat: first authoritative public cut, including tiles subsequently claimed. All connected recipients agreed on the seat, tile and tick.",
                screenshot="First native recipient per table, after all four cuts; further turns can already have occurred by framebuffer capture.",
                screenshots=captures,offlineGallery=prefix+".html",rows=rows)
    if args.previous_receipts:
        same_tile = 0
        same_event = 0
        prior_hashes = set()
        for row in rows:
            prior_path = args.previous_receipts / f"{row['roster']:03}.json"
            prior = json.loads(prior_path.read_text(encoding="utf8"))
            assert row["kinds"] == prior["kinds"] and row["seed"] == prior["seed"] and row["game"] != prior["game"]
            prior_hashes.add(prior["productionSHA256"])
            for seat, cut in row["firstCuts"].items():
                before = prior["firstCuts"][seat]
                same_tile += int(before["tile"] == cut["tile"])
                same_event += int(before == cut)
        assert len(prior_hashes) == 1
        report["previousReleaseComparison"] = {
            "previousProductionSHA256": prior_hashes.pop(),
            "independentSameSeedGames": len(rows),
            "firstDiscardsWithSameFace": same_tile,
            "firstDiscardsWithSameFaceAndTick": same_event,
            "comparedFirstDiscards": len(rows) * 4,
        }
    (dest/(prefix+".json")).write_text(json.dumps(report,ensure_ascii=False,separators=(",",":"))+"\n",encoding="utf8")
    head='''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>有序座次联机实测</title>
<style>body{font:16px system-ui,sans-serif;margin:0 auto;padding:20px;max-width:1230px;background:#172021;color:#edf1ec}header{position:sticky;top:0;background:#172021;padding:8px 0 14px}h1{font-size:24px;margin:4px 0}section{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,410px),1fr));gap:16px}article{background:#243132;padding:12px}h2{font-size:17px;margin:0 0 8px}img{width:100%;height:auto}p{margin:6px 0}.uuid{color:#c0c7bf;font:13px monospace}select{padding:5px}article[hidden]{display:none}</style><header><h1>有序座次的 MC 联机实测</h1><p>175 桌、700 份首弃记录、256 份独立客户端回执。阵容按东、南、西、北排列。牌张编号沿用服务端协议。</p>
<label>真人数 <select id="count"><option value="">全部</option><option>1</option><option>2</option><option>3</option><option>4</option></select></label></header><section>'''
    filter_script = """<script>
const seatCount = document.getElementById("count");
seatCount.addEventListener("change", () => {
    for (const card of document.querySelectorAll("article")) {
        card.hidden = seatCount.value !== "" && card.dataset.count !== seatCount.value;
    }
});
</script>"""
    (dest/(prefix+".html")).write_text(head+"".join(cards)+"</section>"+filter_script+"</html>",encoding="utf8")
    print(report["orderedRosters"],"ordered tables;",private_count,"independent public/private MC receipts",flush=True)


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--source",type=Path,required=True)
    p.add_argument("--output",type=Path,required=True)
    p.add_argument("--release",required=True)
    p.add_argument("--font",default="C:/Windows/Fonts/msyh.ttc")
    p.add_argument("--previous-receipts",type=Path)
    write_receipt(p.parse_args())

