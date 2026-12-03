from pathlib import Path
from itertools import product
from collections import Counter
import argparse,hashlib,json
from PIL import Image, ImageDraw
from publish_natural_calls import back_color

ACTIONS={"chi":"吃","peng":"碰","gang":"明杠","angang":"暗杠","jiagang":"加杠","riichi_cut":"立直"}
WINDS="东南西北"
TYPES=["真人","麻将罗伯特","牌效罗伯特","高性能罗伯特"]
STYLE="""*{box-sizing:border-box}body{font:16px/1.55 system-ui,sans-serif;background:#f7f8f5;color:#25322d;max-width:1280px;margin:22px auto;padding:0 18px}a{color:#145c4c}h1,h2{line-height:1.25}label{margin:5px 14px 8px 0;display:inline-block}select{padding:5px}ul{columns:2}@media(max-width:700px){ul{columns:1}}figure{margin:0;background:#fff;min-width:0}figure img{width:100%;height:auto;display:block}figcaption{padding:5px 8px}.grid{display:grid;gap:12px;grid-template-columns:repeat(auto-fill,minmax(min(235px,100%),1fr))}[hidden]{display:none!important}small{color:#526159}"""
def header(title):
    return f'<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>{title}</title><style>{STYLE}</style><main><h1>{title}</h1>'
def types(roster):
    return [roster >> (2*i) & 3 for i in range(4)]
def seats(roster):
    return [i for i,k in enumerate(types(roster)) if k==0]
def name(roster):
    return '、'.join(WINDS[i]+TYPES[k] for i,k in enumerate(types(roster)))
def digest(p): return hashlib.sha256(p.read_bytes()).hexdigest()

def back_surface_fraction(image, corners):
    # Test the inset of the upward-facing tile surface. Its bounding box also
    # contains the ivory sidewall and, from some seats, the neighboring hand.
    cx=sum(x for x,y in corners)/4
    cy=sum(y for x,y in corners)/4
    polygon=[(round(cx+(x-cx)*.55),round(cy+(y-cy)*.55)) for x,y in corners]
    left=min(x for x,y in polygon)
    top=min(y for x,y in polygon)
    crop=image.crop((left,top,max(x for x,y in polygon)+1,max(y for x,y in polygon)+1)).convert("RGB")
    mask=Image.new("1",crop.size)
    ImageDraw.Draw(mask).polygon([(x-left,y-top) for x,y in polygon],fill=1)
    colors=crop.load()
    count=blue=0
    for y in range(mask.height):
        for x in range(mask.width):
            if mask.getpixel((x,y)):
                r,g,b=colors[x,y]
                blue+=b>r+20 and g>r+6 and b>g+9
                count+=1
    assert count
    return round(blue/count,3),count
def selector(label,attr,choices):
    return '<label>'+label+' <select data-field="'+attr+'"><option value="">全部</option>'+''.join(f'<option value="{value}">{name}</option>' for value,name in choices)+'</select></label>'
FILTER="""<script>const update=()=>{const q=[...document.querySelectorAll('select')];for(const el of document.querySelectorAll('[data-result]')){el.hidden=q.some(s=>s.value && el.dataset[s.dataset.field]!==s.value)}};document.addEventListener('change',update)</script>"""
def publish_case(run,dest,roster,rows):
    humans=seats(roster); assert humans
    dir=dest/f'{roster:03}'
    dir.mkdir(parents=True,exist_ok=True)
    expected=set(product(ACTIONS,humans,['before','after'],humans))
    lookup={}; stats=[]
    for r in rows:
        key=(r['action'],r['actor'],r['stage'],r['viewer'])
        assert key not in lookup and key in expected
        assert r['roster']==roster
        png,=(run/'screenshots').glob('*_'+r['screenshot']+'.png')
        file=dir/(r['screenshot']+'.webp')
        points=r.get('concealedPoints',[])
        colors=[]
        with Image.open(png) as im:
            assert im.size==(1280,800)
            if not file.is_file():
                im.convert('RGB').save(file,quality=94,method=2)
            for p in points:
                assert p['pitch']==90
                sample=dict(key=p['key'],x=p['x'],y=p['y'],blue=back_color(im,p))
                if 'backSurface' in p:
                    sample['surface_blue'],sample['surface_pixels']=back_surface_fraction(im,p['backSurface'])
                colors.append(sample)
        item={k:v for k,v in r.items() if k not in ('concealedPoints','screenshot')}
        item.update(image=file.name,png_sha256=digest(png),webp_sha256=digest(file),concealed_back_samples=colors)
        lookup[key]=item;stats.append(item)
    assert lookup.keys()==expected
    (dir/'verified.json').write_text(json.dumps(stats,ensure_ascii=False,separators=(',',':')),encoding='utf8')
    text=[header(f'阵容 {roster:03} 的自然鸣牌和立直'),f'<p>{name(roster)}。每个动作由真人协议席提交并获裁判确认，图片来自实际 Minecraft 客户端。</p><p><a href="../index.html">所有阵容</a> · <a href="verified.json">种子、裁判序号、四家牌河与图片哈希</a></p>']
    text.append(selector('动作','action',ACTIONS.items())+selector('行动方','actor',[(i,WINDS[i]+'家') for i in humans])+selector('视角','viewer',[(i,WINDS[i]+'家') for i in humans]))
    text.append('<div class="grid">')
    for action,actor,view,stage in product(ACTIONS,humans,humans,['before','after']):
        r=lookup[action,actor,stage,view];caption=f'{WINDS[actor]}家{ACTIONS[action]} · {WINDS[view]}家视角 · '+('操作前' if stage=='before' else '操作后')
        file=r['image'];text.append(f'<figure data-result data-action="{action}" data-actor="{actor}" data-viewer="{view}"><a href="{file}"><img loading="lazy" width="1280" height="800" alt="{caption}" src="{file}"></a><figcaption>{caption}<br><small>种子 {r["seed"]} · 序号 {r["tick"]}</small></figcaption></figure>')
    (dir/'index.html').write_text('\n'.join(text)+'</div>'+FILTER+'</main></html>',encoding='utf8')
    return len(lookup)

def publish_batch(run,dest):
    groups={}
    with (run/'mixed-calls-proof.jsonl').open(encoding='utf8') as f:
        for line in f:
            r=json.loads(line)
            groups.setdefault(r['roster'],[]).append(r)
    assert groups
    for roster,rows in groups.items(): publish_case(run,dest,roster,rows)
    print('Published',len(groups),'rosters /',sum(map(len,groups.values())),'frames',flush=True)

def finish(dest,sha):
    total=actors=cases=surfaces=0
    review=[]
    counts=Counter();rows=[]
    for roster in range(256):
        n=len(seats(roster))
        if not n: continue
        folder=dest/f'{roster:03}'
        records=json.loads((folder/'verified.json').read_text(encoding='utf8'))
        assert len(records)==12*n*n
        for rec in records:
            for point in rec['concealed_back_samples']:
                surfaces+=1
                if point['blue']<.75:
                    review.append(dict(roster=roster,image=rec['image'],**point))
        total+=len(records);actors+=n;cases+=6*n;counts[n]+=len(records)
        rows.append((roster,n,len(records)))
    assert len(rows)==175 and (actors,cases,total)==(256,1536,5376)
    report=dict(jar_sha256=sha,ordered_rosters=len(rows),human_actor_seats=actors,natural_actions=cases,
                human_recipient_views=total,views_by_human_count=dict(sorted(counts.items())),actions=list(ACTIONS),
                concealed_surfaces_sampled=surfaces,concealed_pixel_review=review)
    (dest/'summary.json').write_text(json.dumps(report,indent=2,ensure_ascii=False),encoding='utf8')
    text=[header('175 种混搭阵容的自然动作'),'<p>每个可坐真人的方位都分别洗到吃、碰、明杠、暗杠、加杠和立直。每个在桌真人都分别收到动作前和动作后的私有快照，原生 Minecraft 客户端渲染后检查手牌、副露、分数及牌河。国标初级验证吃碰杠，雀魂预设验证立直。各项在不同种子下产生，同一行可以按种子复查。此项固定瞬间速度；七预设和四档速度的覆盖另列在总报告。</p><p>1,536 次确认动作，共 5,376 个真人视角。<a href="summary.json">核对计数</a> · <a href="../index.html">返回全部测试</a></p>',selector('真人数量','humans',[(i,str(i)) for i in range(1,5)]),'<ul>']
    for roster,n,frames in rows:
        text.append(f'<li data-result data-humans="{n}"><a href="{roster:03}/index.html">{roster:03} · {name(roster)}</a>　<small>{frames} 帧</small></li>')
    (dest/'index.html').write_text('\n'.join(text)+'</ul>'+FILTER+'</main></html>',encoding='utf8')
    print(report,flush=True)

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('mode',choices=['batch','finish']);p.add_argument('destination',type=Path);p.add_argument('source');args=p.parse_args()
    if args.mode=='batch': publish_batch(Path(args.source),args.destination)
    else: finish(args.destination,args.source)

