from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
from collections import Counter
import argparse,hashlib,json,shutil

ACTIONS={"chi":"吃","peng":"碰","gang":"明杠","angang":"暗杠","jiagang":"加杠","riichi_cut":"立直"}
WINDS="东南西北"

def read_rows(directory):
    rows=[json.loads(line) for line in (directory/'natural-calls.jsonl').read_text(encoding='utf8').splitlines()]
    assert len(rows)==96 and len({(r['case'],r['stage'],r['viewer']) for r in rows})==96
    assert Counter(r['action'] for r in rows)=={a:16 for a in ACTIONS}
    return {(r['case'],r['stage'],r['viewer']):r for r in rows}

def locate(directory,row,suffix=''):
    path,=(directory/'screenshots').glob('*_'+row['screenshot']+suffix+'.png')
    return path

def sample_pixels(image,point):
    x,y=round(point['x']),round(point['y'])
    patch=image.crop((x-5,y-5,x+6,y+6)).convert('RGB')
    return list(patch.get_flattened_data()) if hasattr(patch,'get_flattened_data') else list(patch.getdata())

def back_color(image,point):
    pixels=sample_pixels(image,point)
    return round(sum(b>r+20 and g>r+6 and b>g+9 for r,g,b in pixels)/len(pixels),3)

def changed(first,second,point):
    pixels=zip(sample_pixels(first,point),sample_pixels(second,point))
    return round(sum(max(abs(x-y) for x,y in zip(a,b))>18 for a,b in pixels)/121,3)

def crop_four(image,pts):
    xs=[int(p['x']) for p in pts]; ys=[int(p['y']) for p in pts]
    return image.crop((min(xs)-26,min(ys)-35,max(xs)+27,max(ys)+32)).convert('RGB')

def export(baseline,final,out,manifestfile):
    manifest=json.loads(manifestfile.read_text(encoding='utf8'))
    digest=manifest['sha256']
    assert hashlib.sha256((final/'mods'/manifest['file']).read_bytes()).hexdigest()==digest
    old=read_rows(baseline); new=read_rows(final)
    assert old.keys()==new.keys()
    out.mkdir(exist_ok=True,parents=True)
    frames=out/'frames'
    frames.mkdir(exist_ok=True)
    stats=[]; results=[]; comparisons=[]
    for key,r in new.items():
        prior=old[key]
        assert all(prior[v]==r[v] for v in ('case','action','viewer','actor','tick','seed','stage'))
        files={}
        checking=r['action']=='angang' and r['stage']=='after'
        for suffix in ('','-pointed','-away') if checking else ('',):
            path=locate(final,r,suffix)
            dest=frames/(r['screenshot']+suffix+'.png')
            shutil.copyfile(path,dest)
            files[suffix]=dest.relative_to(out).as_posix()
        results.append({**{k:v for k,v in r.items() if k not in ('concealedPoints','screenshot')},'files':files})
        if not checking: continue
        pts=r['concealedPoints']
        assert pts and all(p['pitch']==90 and p['known']==(r['viewer']==r['actor']) for p in pts)
        target=len(pts)//2
        with Image.open(locate(baseline,prior)) as orig, Image.open(out/files['']) as rest, Image.open(out/files['-pointed']) as hovering, Image.open(out/files['-away']) as away:
            assert all(im.size==(1280,800) for im in (orig,rest,hovering,away))
            baseline_color=[back_color(orig,p) for p in prior['concealedPoints']]
            at_rest=[back_color(rest,p) for p in pts]
            pointed=[back_color(hovering,p) for p in pts]
            restored=[back_color(away,p) for p in pts]
            stats.append(dict(case=r['case'],viewer=r['viewer'],actor=r['actor'],selected=target,
                         rc7=baseline_color,rc8=at_rest,pointed=pointed,away=restored,
                         hover_change=[changed(rest,hovering,p) for p in pts],
                         after_exit_change=[changed(rest,away,p) for p in pts]))
            comparisons.append((r['actor'],r['viewer'],*[crop_four(im,points) for im,points in ((orig,prior['concealedPoints']),(rest,pts),(hovering,pts),(away,pts))]))
    (out/'results.json').write_text(json.dumps(dict(jar_sha256=digest,views=results,pixel_checks=stats),ensure_ascii=False,indent=2),encoding='utf8')
    for s in stats:
        assert min(s['rc8']+s['away'])>.75,('blue back',s)
        assert max(s['after_exit_change'])<.1,('hover exit',s)
        for i,delta in enumerate(s['hover_change']):
            private=i==s['selected'] and s['actor']==s['viewer']
            if private: assert delta>.75,('owner hover reveal',s)
            else: assert delta<.1 and s['pointed'][i]>.75,('unchanged blue backs',s)
    assert len(stats)==8 and len(results)==96
    font=ImageFont.truetype('C:/Windows/Fonts/msyh.ttc',19)
    columns=4
    sheet=Image.new('RGB',(1120,70+len(comparisons)*75),(243,246,242))
    draw=ImageDraw.Draw(sheet)
    for i,title in enumerate(('RC7 静止','RC8 静止','指向一张','移开指针')):
        draw.text((164+i*232,13),title,font=font,fill=(31,49,45))
    for i,(act,view,*images) in enumerate(sorted(comparisons,key=lambda t:(t[0],t[1]!=t[0]))):
        y=58+i*75
        draw.text((10,y+6),WINDS[act]+'家 · '+('本人' if act==view else '对家'),font=font,fill=(31,49,45))
        for j,pic in enumerate(images):
            pic.thumbnail((218,60))
            sheet.paste(pic,(159+j*232,y))
    sheet.save(out/'backs-before-after.jpg',quality=95)
    title='自然对局的吃、碰、杠与立直'
    text=['<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>'+title+'</title><style>body{font:16px/1.65 system-ui,sans-serif;max-width:1200px;padding:0 20px 60px;margin:auto;background:#fafaf7;color:#20312c}h1,h2{line-height:1.2}a{color:#195e56}img{max-width:100%;height:auto}section{border-top:1px solid #b8c7be;padding:13px 0}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(225px,1fr));gap:12px}figure{margin:0}figcaption{font-size:.92rem}</style><h1>'+title+'</h1><p>两个人类协议席位和两个机器人正常洗牌，对局裁判接受操作之后，向本人和另一玩家发送各自的私有快照。分别将操作前后的快照交给原生 Minecraft 客户端，得到 24 个案例、96 张画面。国标用来验证吃碰杠，雀魂规用来验证立直。每个方位都有人实际宣告过六类动作。下列图组呈现私有快照渲染；报告首页另有真人界面点击到服务端确认的录像。</p><p><a href="results.json">逐帧种子、视角和像素测量</a> · <a href="../index.html">全部测试</a></p><h2>暗杠牌背和本人悬停</h2><p>四个方位各看两次。本人指向其中一张才翻开这张，移开后四张恢复牌背；另一名玩家在相同位置指向时仍然看到四张牌背。取自实际画面的原像素局部。</p><a href="backs-before-after.jpg"><img src="backs-before-after.jpg" alt="东南西北暗杠修复前后及本人和对家悬停"></a>']
    for action,name in ACTIONS.items():
        for seat in range(4):
            rows=sorted([r for r in results if r['actor']==seat and r['action']==action],key=lambda r:(r['viewer']!=seat,r['stage']!='before'))
            assert len(rows)==4
            text.append('<section><h2>'+WINDS[seat]+'家'+name+'</h2><p>牌山种子 '+str(rows[0]['seed'])+'</p><div class="grid">')
            for r in rows:
                caption=WINDS[r['viewer']]+'家视角 · '+('操作前' if r['stage']=='before' else '操作后')
                file=r['files']['']
                links=' '.join('<a href="'+v+'">'+t+'</a>' for k,t in [('-pointed','悬停'),('-away','移开')] if (v:=r['files'].get(k)))
                text.append(f'<figure><a href="{file}"><img loading="lazy" src="{file}" alt="{caption}"></a><figcaption>{caption}　{links}</figcaption></figure>')
            text.append('</div></section>')
    (out/'index.html').write_text('\n'.join(text)+'</html>',encoding='utf8')
    print('Verified',len(stats),'concealed-kong pairs,',len(results),'native frames,',sum(len(r['files']) for r in results),'PNGs')

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    for name in ('baseline','final','out','manifest'): parser.add_argument(name,type=Path)
    opts=parser.parse_args()
    export(opts.baseline,opts.final,opts.out,opts.manifest)

