"""Verify every preset/speed/seat framebuffer, then publish an offline full-size image index."""
import argparse
import csv
import hashlib
import html
import json
from collections import Counter
from pathlib import Path
from PIL import Image, ImageDraw, ImageStat

from publish_mixed_views import PRESETS, SPEEDS, SEATS


def page(title, body):
    return (f'<!doctype html><html lang="zh-CN"><meta charset="utf-8">'
            '<meta name="viewport" content="width=device-width,initial-scale=1">'
            f'<title>{html.escape(title)}</title><style>body{{margin:2em auto;padding:0 1em;max-width:1200px;'
            'font:16px/1.5 system-ui,sans-serif;background:#f5f5ef;color:#18332b}'
            'a{color:#145c4b}main{display:grid;grid-template-columns:repeat(auto-fit,minmax(245px,1fr));gap:1em}'
            'figure{margin:0}img{width:100%;height:auto;display:block}figcaption{margin-top:.25em}'
            'label,select{margin-right:.5em}td,th{text-align:left;padding:.3em .65em}table{overflow:auto}'
            f'</style><h1>{html.escape(title)}</h1>{body}</html>')


def crop_hash(rgb, rectangle):
    return hashlib.sha256(rgb.crop(rectangle).tobytes()).hexdigest()


def hand_label_margins(rgb, count, frame):
    # The native suite fixes GUI scale 2 and a 1280x800 framebuffer.
    left = 2 * ((640 - 35 * count) // 2)
    insets = []
    for index in range(count):
        x = left + 70 * index
        cell = rgb.crop((x,752,x+68,790)).convert("L")
        assert cell.crop((0,0,68,1)).getextrema()==(0,0), (frame,index,"top edge")
        assert cell.crop((0,37,68,38)).getextrema()==(0,0), (frame,index,"bottom edge")
        bounds=cell.point(lambda v:255 if v>=145 else 0).getbbox()
        assert bounds is not None, (frame,index,"missing label")
        x1,y1,x2,y2=bounds
        insets.append(min(x1,68-x2,y1,38-y2))
    assert insets and min(insets)>=2, (frame,"clipped hand label",insets)
    return min(insets)


def preset_gallery(suite, tag, preset, dest, expected_hash):
    run = suite / f"{tag}-all-views-{preset}"
    jar, = (p for p in (run / "mods").glob("salasasa-*.jar") if "test" not in p.name)
    assert hashlib.sha256(jar.read_bytes()).hexdigest() == expected_hash
    source = {p.stem.split("_", 1)[-1]: p for p in (run/"screenshots").glob("*-roster-*-view-*.png")}
    expected = {(p,s) for p in range(256) for s in range(4) if ((p >> (2*s)) & 3) == 0}
    counts, metadata = Counter(), []
    for speed, translated in SPEEDS.items():
        prefix = f"{preset}-{speed}"
        output = dest / prefix
        output.mkdir(parents=True, exist_ok=True)
        lines = (run / (prefix + "-mixed-seat-proof.jsonl")).read_text(encoding="utf-8").splitlines()
        rows = [json.loads(line) for line in lines]
        assert len(rows) == 256 and {(r["roster"],r["viewer"]) for r in rows} == expected
        cards = []
        overview = Image.new("RGB",(8*180, 4*132), "#22392f")
        draw = ImageDraw.Draw(overview)
        for i,r in enumerate(rows):
            assert r["preset"] == preset and r["speed"] == speed and min(r["riverCounts"]) > 0
            roster, seat = r["roster"], r["viewer"]
            shot = f"{prefix}-roster-{roster:03d}-view-{seat}"
            assert r["screenshot"] == shot and r["kinds"][seat] == -1
            path = source[shot]
            with Image.open(path) as image:
                assert image.size == (1280,800)
                rgb = image.convert("RGB")
            center = (260,125,1020,460)
            # Check actual table pixels independently from the scene-model assertions.
            assert ImageStat.Stat(rgb.crop(center).convert("L")).stddev[0] > 18, shot
            inner_hash = crop_hash(rgb,center)
            inset = hand_label_margins(rgb,r["handCount"],shot)
            target = output / f"{roster:03d}-{seat}.webp"
            if not target.is_file():
                rgb.save(target,"WEBP",quality=94,method=1)
            if i % 8 == 0:
                x, y = (i//8 % 8)*180, (i//8//8)*132
                reduced=rgb.resize((180,112),Image.Resampling.LANCZOS)
                overview.paste(reduced,(x,y))
                draw.text((x+3,y+113),f"{roster:03d} / {'ESWN'[seat]}",fill="white")
            raw_sha = hashlib.sha256(path.read_bytes()).hexdigest()
            web_sha = hashlib.sha256(target.read_bytes()).hexdigest()
            river = "/".join(map(str,r["riverCounts"]))
            count = r["kinds"].count(-1)
            caption = f"阵容 {roster:03d} · {SEATS[seat]}家 · {count} 位真人"
            cards.append(f'<figure data-players="{count}" data-seat="{seat}"><a href="{target.name}">'
                         f'<img loading="lazy" width="1280" height="800" src="{target.name}" alt="{caption}"></a>'
                         f'<figcaption>{caption}<br>{html.escape(" / ".join(r["labels"]))}</figcaption></figure>')
            metadata.append([preset,speed,roster,seat,count,r["seed"],r["tick"],river,
                             f"{prefix}/{target.name}",web_sha,raw_sha,inner_hash,r["handCount"],inset])
            counts[count]+=1
        overview.save(output/"sample.jpg",quality=91)
        filters=('<label>真人数<select id="players"><option value="">全部</option>'+
                 ''.join(f'<option value="{i}">{i}</option>' for i in range(1,5))+'</select></label>'
                 '<label>观察席<select id="seat"><option value="">全部</option>'+
                 ''.join(f'<option value="{i}">{s}</option>' for i,s in enumerate(SEATS))+'</select></label>')
        body = ('<p><a href="../index.html">返回全部预设和速度</a></p><p>'+filters+'<output>256 张</output></p>'
                '<main>'+''.join(cards)+'</main><script>'
                'const controls=[...document.querySelectorAll("select")];'
                'controls.forEach(s=>s.onchange=()=>{let n=0;for(const c of document.querySelectorAll("figure")){'
                'c.hidden=controls.some(f=>f.value&&f.value!==c.dataset[f.id]);if(!c.hidden)++n}'
                'document.querySelector("output").value=n+" 张"});</script>')
        (output/"index.html").write_text(page(f"{PRESETS[preset]} · {translated}",body),encoding="utf8")
    assert len(source)==1024 and counts=={1:432,2:432,3:144,4:16}
    with (dest/(preset+".csv")).open("w",encoding="utf-8-sig",newline="") as f:
        writer=csv.writer(f)
        writer.writerow(("preset","speed","roster","viewer","human_count","seed","event_index",
                         "visible_rivers","image","image_sha256","native_png_sha256","inner_rgb_sha256",
                         "hand_buttons","minimum_hand_glyph_inset_px"))
        writer.writerows(metadata)


def finish(dest, sha):
    rows=[]
    for preset in PRESETS:
        with (dest/(preset+".csv")).open(encoding="utf-8-sig",newline="") as f:
            rows.extend(csv.DictReader(f))
    assert len(rows)==7168
    for key in ("image","image_sha256","native_png_sha256","inner_rgb_sha256"):
        assert len({r[key] for r in rows})==len(rows),key
    counts = Counter(r["human_count"] for r in rows)
    assert counts=={"1":3024,"2":3024,"3":1008,"4":112}
    body=('<p>175 种有序座次 × 七种规则预设 × 四档速度，共 4,900 桌。'
          '一个原生 Minecraft 客户端载入生产裁判实际发给各真人座位的私有快照。每桌保留所有真人视角，'
          '合计 7,168 张 1280 × 800 实机截图。点击图片可看大图，逐帧 CSV 记录种子、观察席、四家河牌数和原始截图哈希。</p>'
          f'<p>发行 JAR SHA-256 <code>{sha}</code></p><table><thead><tr><th>规则</th>'+
          ''.join(f'<th>{name}</th>' for name in SPEEDS.values())+'<th>核对数据</th></tr></thead><tbody>')
    for preset,name in PRESETS.items():
        body+='<tr><th>'+name+'</th>'+''.join(f'<td><a href="{preset}-{s}/index.html">256 张</a></td>'
                                                 for s in SPEEDS)+f'<td><a href="{preset}.csv">CSV</a></td></tr>'
    (dest/"index.html").write_text(page("人机混搭全组合实机图集",body+"</tbody></table>"),encoding="utf8")
    (dest/"summary.json").write_text(json.dumps(dict(jar_sha256=sha,rosters=175,seats_per_batch=256,
        presets=7,speeds=4,table_cases=4900,frames=7168,frames_by_humans=counts,
        hand_buttons=sum(int(r["hand_buttons"]) for r in rows),
        minimum_hand_glyph_inset_px=min(int(r["minimum_hand_glyph_inset_px"]) for r in rows)),
        indent=2),encoding="utf8")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite",type=Path)
    parser.add_argument("tag")
    parser.add_argument("destination",type=Path)
    parser.add_argument("sha")
    parser.add_argument("part",choices=[*PRESETS,"finish"])
    args=parser.parse_args()
    if args.part=="finish":
        finish(args.destination,args.sha)
    else:
        preset_gallery(args.suite,args.tag,args.part,args.destination,args.sha)
