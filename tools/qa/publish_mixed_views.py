"""Publish the native screenshots of all four-seat mixed rosters as an offline gallery."""
import argparse
import csv
import hashlib
import html
import json
import os
from pathlib import Path
import shutil

from PIL import Image, ImageDraw, ImageFont


PRESETS = {"beginner": "国标 · 初级", "intermediate": "国标 · 中级", "advanced": "国标 · 高级",
           "majsoul": "立直 · 雀魂规", "tenhou": "立直 · 天凤规",
           "sichuan": "四川 · 血战到底", "sichuan_exchange": "四川 · 换三张"}
SPEEDS = {"instant": "瞬间", "fast": "快速", "medium": "中速", "slow": "慢速"}
SEATS = "东南西北"


def export(run, dest):
    shots = {f.stem.split("roster-", 1)[-1]: f for f in (run / "screenshots").glob("*roster-*-view-*.png")}
    rows = [json.loads(line) for line in (run / "mixed-seat-proof.jsonl").read_text(encoding="utf-8").splitlines()]
    expected = {(i, s) for i in range(256) for s in range(4) if ((i >> (2 * s)) & 3) == 0}
    assert len(rows) == len(shots) == 256 and {(r["roster"], r["viewer"]) for r in rows} == expected
    assert {r["preset"] for r in rows} == set(PRESETS) and {r["speed"] for r in rows} == set(SPEEDS)
    raw, thumbs = dest / "raw", dest / "thumbs"
    raw.mkdir(parents=True, exist_ok=True)
    thumbs.mkdir(exist_ok=True)
    production = next(p for p in (run / "mods").glob("salasasa-*.jar") if "test" not in p.name)
    with production.open("rb") as stream:
        build_hash = hashlib.file_digest(stream, "sha256").hexdigest()
    for row in rows:
        name = row["screenshot"]
        shot = shots[name.removeprefix("roster-")]
        target = raw / (name + ".png")
        if target.exists() and not target.samefile(shot):
            with target.open("rb") as existing, shot.open("rb") as source:
                if hashlib.file_digest(existing,"sha256").digest() != hashlib.file_digest(source,"sha256").digest():
                    raise ValueError("Choose a fresh output directory for a different native run")
        if not target.exists():
            try:
                os.link(shot, target)
            except OSError:
                shutil.copyfile(shot, target)
        with Image.open(target) as image:
            assert image.size == (1280,800)
            thumbnail = thumbs / (name + ".jpg")
            if not thumbnail.exists():
                image.thumbnail((320,200), Image.Resampling.LANCZOS)
                image.convert("RGB").save(thumbnail, quality=86)
        with target.open("rb") as stream:
            row["sha256"] = hashlib.file_digest(stream,"sha256").hexdigest()
    assert len({r["sha256"] for r in rows}) == 256, "Duplicate framebuffers"
    with (dest/"frames.csv").open("w",newline="",encoding="utf-8-sig") as f:
        writer = csv.writer(f)
        writer.writerow(["阵容号","观察席","规则预设","机器人速度","种子","行动序号","东","南","西","北","四席河牌数","PNG","SHA-256"])
        for r in rows:
            writer.writerow([r["roster"],SEATS[r["viewer"]],PRESETS[r["preset"]],SPEEDS[r["speed"]],
                             r["seed"],r["tick"],*r["labels"],"/".join(map(str,r["riverCounts"])),
                             "raw/"+r["screenshot"]+".png",r["sha256"]])
    esc = html.escape
    def choices(values):
        return '<option value="">全部</option>' + ''.join(f'<option value="{k}">{v}</option>' for k,v in values.items())
    cards = []
    for r in rows:
        name = r["screenshot"]
        caption = f'阵容 {r["roster"]:03d} · {SEATS[r["viewer"]]}家视角'
        roster = " / ".join(r["labels"])
        cards.append(f'<article data-rule="{r["preset"]}" data-people="{r["kinds"].count(-1)}" '
                     f'data-speed="{r["speed"]}" data-seat="{r["viewer"]}"><a href="raw/{name}.png">'
                     f'<img loading="lazy" width="320" height="200" alt="{caption}" src="thumbs/{name}.jpg"></a>'
                     f'<h2>{caption}</h2><p>{PRESETS[r["preset"]]} · {SPEEDS[r["speed"]]}</p><p>{esc(roster)}</p></article>')
    (dest/"index.html").write_text(
        '<!doctype html><html lang="zh"><meta charset="utf-8"><meta name="viewport" content="width=device-width">'
        '<title>混搭阵容实机图集</title><style>*{box-sizing:border-box}body{margin:auto;max-width:1450px;'
        'padding:24px;font:16px/1.5 system-ui,sans-serif;color:#e8e8d8;background:#122423}h1{margin:0}'
        'a{color:#ffc288}header p{margin:4px 0}nav{display:flex;gap:16px;flex-wrap:wrap;margin:18px 0}'
        'select{padding:4px;margin-left:5px}main{display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));'
        'gap:18px}article{background:#203332;padding:10px}article[hidden]{display:none}article img{width:100%;height:auto;display:block}'
        'article h2{font-size:16px;margin:7px 0 2px}article p{font-size:13px;margin:0;color:#d3ddcd}output{color:#ffc288}'
        '</style><header><h1>混搭阵容实机图集</h1><p>175 种有序阵容，256 个真人座位视角。'
        '同一个 Minecraft 客户端逐一渲染本地引擎实际发给各座位的私有快照，点击可看 1280 × 800 原图。</p>'
        '<p>座位名单依次为东、南、西、北。每种阵容取一个规则与速度组合。</p>'
        f'<p><a href="frames.csv">逐帧 CSV</a> · <a href="roster-examples.jpg">代表阵容拼图</a> · '
        f'<a href="four-human-seats.jpg">四真人视角对照</a></p><small>生产 JAR SHA-256 {build_hash}</small></header>'
        '<nav>'+''.join(f'<label>{title}<select id="{key}">{choices(vals)}</select></label>' for key,title,vals in [
            ("rule","规则",PRESETS),("people","真人人数",{str(i):str(i) for i in range(1,5)}),
            ("speed","速度",SPEEDS),("seat","观察席",{str(i):s for i,s in enumerate(SEATS)})])
        +'<output>256 张</output></nav><main>'+''.join(cards)+'</main><script>'
        'const filters=[...document.querySelectorAll("select")],cards=[...document.querySelectorAll("article")];'
        'filters.forEach(f=>f.onchange=()=>{let n=0;for(const c of cards){c.hidden=filters.some(s=>s.value && '
        'c.dataset[s.id]!==s.value);if(!c.hidden)n++}document.querySelector("output").value=n+" 张"})'
        '</script></html>',encoding="utf-8")
    return rows


def contact(rows, raw, output, heading, fontpath, columns):
    font = ImageFont.truetype(str(fontpath),20)
    small = ImageFont.truetype(str(fontpath),16)
    compact = ImageFont.truetype(str(fontpath),13)
    width, height = 448, 328
    sheet = Image.new("RGB",(columns*width+16,58+((len(rows)+columns-1)//columns)*height),(19,36,35))
    draw = ImageDraw.Draw(sheet)
    draw.text((12,12),heading,font=font,fill="#ffbe87")
    for i,r in enumerate(rows):
        x,y = 8+i%columns*width,55+i//columns*height
        with Image.open(raw/(r["screenshot"]+".png")) as image:
            image.thumbnail((width-8,272),Image.Resampling.LANCZOS)
            sheet.paste(image,(x,y))
        draw.text((x,y+274),f'{PRESETS[r["preset"]]} · {SPEEDS[r["speed"]]} · {SEATS[r["viewer"]]}家视角',
                  font=small,fill="white")
        players = f'#{r["roster"]:03d}   '+ " / ".join(r["labels"])
        draw.text((x,y+298),players,font=small if small.getlength(players)<width-8 else compact,fill="#d1dcce")
    sheet.save(output,quality=92,optimize=True)


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run",type=Path)
    parser.add_argument("dest",type=Path)
    parser.add_argument("--font",type=Path,default=Path("C:/Windows/Fonts/msyh.ttc"))
    args=parser.parse_args()
    rows=export(args.run,args.dest)
    four=[r for r in rows if r["roster"]==0]
    selected=[]
    for i,preset in enumerate(PRESETS):
        candidates=[r for r in rows if r["preset"]==preset]
        selected.append(min(candidates,key=lambda r:(abs(r["kinds"].count(-1) - (1+i%3)),
                              r["viewer"] != i%4, -len(set(r["kinds"])),r["roster"])))
    selected.append(four[-1])
    contact(selected,args.dest/"raw",args.dest/"roster-examples.jpg","混搭阵容 · 七种预设与四个真人座位",
            args.font,2)
    contact(four,args.dest/"raw",args.dest/"four-human-seats.jpg","同一局四位真人 · 各自收到的手牌",
            args.font,2)
