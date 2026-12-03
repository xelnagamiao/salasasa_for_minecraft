"""Compare paired Minecraft framebuffers for identical private inputs on two frozen releases."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from PIL import Image,ImageChops
import argparse,csv,json,re

PRESETS=('beginner','intermediate','advanced','majsoul','tenhou','sichuan','sichuan_exchange')
SPEEDS=('instant','fast','medium','slow')
TABLE=(176,90,1104,674)
THRESHOLD=18
LUT=[0 if i<=THRESHOLD else 255 for i in range(256)]

def visible_masks(row):
    players=row['packet']['game_info']['players_info']
    return sum(2 in group[::2] for player in players for group in player['combination_mask'])

def load_inputs(q,tag,preset,speed):
    path=q/('extended-visuals-'+tag)/'inputs'/preset/(preset+'-'+speed+'.jsonl')
    return {(r['roster'],r['viewer']):r for line in path.open(encoding='utf8') if (r:=json.loads(line))}

def snapshots(q,tag,preset,speed):
    folder=q/f'{tag}-all-views-{preset}'/'screenshots'
    return {(int(m[1]),int(m[2])):p for p in folder.glob(f'*_{preset}-{speed}-roster-*-view-*.png')
            if (m:=re.search(r'-roster-(\d+)-view-(\d+)\.png$',p.name))}

def compare(a,b):
    with Image.open(a) as old, Image.open(b) as new:
        assert old.size==new.size==(1280,800)
        delta=ImageChops.difference(old.convert('RGB'),new.convert('RGB'))
        r,g,b=delta.split()
        maxdiff=ImageChops.lighter(ImageChops.lighter(r,g),b)
        significant=maxdiff.point(LUT)
        table=significant.crop(TABLE)
        count=table.histogram()[255]
        box=table.getbbox()
        if box: box=[box[0]+TABLE[0],box[1]+TABLE[1],box[2]+TABLE[0],box[3]+TABLE[1]]
        return significant.histogram()[255],count,box

def batch(q,old,new,dest,preset,speed):
    a=snapshots(q,old,preset,speed);b=snapshots(q,new,preset,speed)
    oa=load_inputs(q,old,preset,speed);ob=load_inputs(q,new,preset,speed)
    assert a.keys()==b.keys()==oa.keys()==ob.keys() and len(a)==256
    rows=[]
    for key in sorted(a):
        ra=oa[key];rb=ob[key]
        for v in (ra,rb):
            packet=v['packet']
            packet.pop('gamestate_id',None)
            packet['game_info'].pop('gamestate_id',None)
            for restore in packet.get('settlement_restore',[]): restore.pop('gamestate_id',None)
        assert ra==rb,(preset,speed,key)
        full,table,box=compare(a[key],b[key])
        rows.append(dict(preset=preset,speed=speed,roster=key[0],viewer=key[1],
                    concealed_groups=visible_masks(rb),full_changed=full,table_changed=table,bbox=box))
    print(preset,speed,'max table change',max(r['table_changed'] for r in rows),flush=True)
    return rows

def write_report(q,old,new,dest,rows):
    dest.mkdir(parents=True,exist_ok=True)
    csvpath=dest/'pairs.csv'
    with csvpath.open('w',encoding='utf-8-sig',newline='') as f:
        writer=csv.DictWriter(f,fieldnames=rows[0].keys())
        writer.writeheader();writer.writerows(rows)
    summary={'matched_input_frames':len(rows),'threshold_per_rgb_channel':THRESHOLD,'table_rectangle_px':TABLE,
             'no_change_over_threshold_in_table':sum(r['table_changed']==0 for r in rows),
             'no_change_over_threshold_fullscreen':sum(r['full_changed']==0 for r in rows),
             'frames_with_concealed_group':sum(r['concealed_groups']>0 for r in rows),
             'full_size':[1280,800],'max_table_pixels':max(r['table_changed'] for r in rows)}
    (dest/'summary.json').write_text(json.dumps(summary,indent=2),encoding='utf8')
    selected=[]
    for p in PRESETS:
        for masked in (True,False):
            pool=[r for r in rows if r['preset']==p and bool(r['concealed_groups'])==masked]
            if pool: selected.append(max(pool,key=lambda r:r['table_changed']))
    text=['<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>同局面的跨版本像素复核</title><style>body{font:16px/1.6 system-ui,sans-serif;max-width:1200px;margin:auto;padding:24px;color:#25322d}a{color:#185a53}img{max-width:100%;height:auto}figure{margin:24px 0}</style><h1>同局面的跨版本像素复核</h1>',
          '<p>两版使用同一个私有牌局输入，仅运行时分配的对局 ID 不同。按每个原生 PNG 的 RGB 像素比较；任一颜色通道相差超过 18 即计入。分别记录整窗，以及原图中坐标 (176,90) 至 (1104,674) 的桌面区域。世界光照、指示器闪动等呈现时差也会计入。热图中的亮点只表示像素发生变化。</p>',
          f'<p>共 {len(rows):,} 对，其中 {summary["no_change_over_threshold_in_table"]:,} 对桌面区全部像素差值均在阈值内。<a href="pairs.csv">逐对结果与差异边界</a> · <a href="summary.json">汇总</a> · <a href="../index.html">返回全部验收</a></p>',
          '<p>下列图片在各预设分别选取「有暗杠」与「无暗杠」组中桌面差异像素最多的一帧，每行依次为 RC7、RC8、放大的像素差异。点击文字可开两版完整画面。</p>']
    for r in selected:
        p,s=r['preset'],r['speed'];key=(r['roster'],r['viewer'])
        files=[snapshots(q,t,p,s)[key] for t in (old,new)]
        with Image.open(files[0]) as a,Image.open(files[1]) as b:
            a=a.convert('RGB').crop(TABLE);b=b.convert('RGB').crop(TABLE)
            heat=ImageChops.difference(a,b).point(lambda x:min(255,5*x))
            sheet=Image.new('RGB',(1170,245))
            for i,im in enumerate((a,b,heat)):
                sheet.paste(im.resize((390,245),Image.Resampling.LANCZOS),(i*390,0))
        roster,viewer=key
        name=f'{p}-{s}-{roster:03}-{viewer}.jpg';sheet.save(dest/name,quality=93)
        link=f'{p}-{s}/{roster:03}-{viewer}.webp'
        text.append(f'<figure><img src="{name}" alt="前后桌面与差异图"><figcaption>{p} · {s} · 阵容 {roster:03} · {"东南西北"[viewer]}家 · 暗杠组数 {r["concealed_groups"]} · 桌面区差异 {r["table_changed"]:,} 像素。<a href="../all-seat-views/{link}">RC7</a> / <a href="../all-seat-views-final/{link}">RC8</a></figcaption></figure>')
    (dest/'index.html').write_text('\n'.join(text)+'</html>',encoding='utf8')

if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('suite',type=Path);p.add_argument('before');p.add_argument('after');p.add_argument('destination',type=Path);p.add_argument('--workers',type=int,default=2)
    args=p.parse_args(); jobs=[(p,s) for p in PRESETS for s in SPEEDS]
    def pair(job): return batch(args.suite,args.before,args.after,args.destination,*job)
    with ThreadPoolExecutor(max_workers=args.workers) as pool: rows=[r for group in pool.map(pair,jobs) for r in group]
    assert len(rows)==7168
    write_report(args.suite,args.before,args.after,args.destination,rows)

