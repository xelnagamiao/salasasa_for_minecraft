"""Publish complete, verified native framebuffer captures from a disposable QA run."""
import argparse
import hashlib
from html import escape
import json
import shutil
from pathlib import Path

TABLE = [
    ("01-empty-table", "未建房的空桌", "旁观者瞄准桌面。四把椅子已经放好，桌上方没有房名或规则。"),
    ("02-local-rules", "本地房间与桌规", "桌主创建了国标中级东风局「青竹茶室」。瞄准桌面会轮换显示所选规则。"),
    ("03-account-seat", "账号已绑定", "等候室中，桌主的 Salasasa 名字变为橙色，右边出现绿色网络标记，资料按钮可以点击。"),
    ("03-account-profile", "从座位点开资料", "点击已登录玩家的资料，打开的是该平台账号的公开档案。"),
    ("03-account-local-world", "绑定后仍是本地房", "桌主完成账号验证但尚未公开房间。旁观者看到的桌牌仍是本地国标局。"),
    ("04-online-world", "房间公开成功", "专用 Salasasa 服务返回有效房号后，旁观者看见桌上方的网络图标和「在线房间」。"),
    ("05-playing-world", "开局后的世界牌桌", "进入同一个在线对局，桌上浮字提示「实时观战」。"),
    ("05-watch-entry", "点击真人正在使用的座位", "旁观者打开实时观战入口，席位仍归原先的真人。"),
    ("05-authorized-watch", "登录后实时观战", "第二个 Minecraft 客户端完成平台登录后收到桌主的席位视角。"),
]
LIBRARY = [
    ("01-lobby","大厅入口","通过实机坐下并登录专用平台，进入联网大厅。"),
    ("02-queues","选择匹配场次","队列与等待人数直接来自 Salasasa 匹配服务。"),
    ("03-queued","已加入队列","点击初级半庄后，等服务端确认队列成员身份。"),
    ("04-cancelled","取消匹配","点击取消全部匹配，服务端返回已退出。"),
    ("05-records","个人云牌谱列表","测试库通过真实平台牌谱存储路径载入一次已结束的国标规则引擎对局，席位昵称替换为测试账号。"),
    ("06-record-open","打开云牌谱","输入牌谱 ID 后从平台取得完整记录，将开局状态投影到 Minecraft 牌桌。"),
    ("07-switched-seat","单步与换视角","前进一步并选择第二席，原牌局和当前步骤保持一致。"),
    ("08-playing","跨局、倒退与自动播放","切到下一局再返回第一局，开始连续播放。"),
    ("09-delayed-list","大厅延时观战列表","四个独立测试账号通过真实国标初级排位匹配开局，该桌出现在平台的观战清单。"),
    ("10-delayed-board","加入大厅观战","等平台自身的观战延时结束后，MC 收到这张桌的已公开牌谱进度。"),
    ("11-live-update","收到后续出牌","同一观众持续接收服务端新增的局内步骤。"),
    ("12-match-found","匹配成功","另一批三个测试账号加入了 MC 玩家选择的场次，服务端确认配桌。"),
    ("13-ranked-game","从排位进入正式对局","原生 MC 玩家直接取得自己的牌，并与另外三个协议客户端核对为同一个对局 ID。"),
]
CSS="""
*{box-sizing:border-box}body{margin:0;background:#142321;color:#ebefea;font:16px/1.55 system-ui,"Microsoft YaHei",sans-serif}
main{max-width:1060px;margin:auto;padding:32px 16px 60px}h1{font-size:clamp(26px,4vw,40px);margin:0 0 8px}header p{color:#b6c8bd;margin:0 0 16px}
nav{display:flex;flex-wrap:wrap;gap:5px 17px;margin:12px 0 28px}a{color:#dcbf82;text-underline-offset:3px}
figure{margin:0 0 34px}img{display:block;width:100%;height:auto;border:1px solid #44544b;background:#24332b}h2{font-size:21px;margin:0 0 4px}
figcaption p{color:#c4cec4;margin:0 0 10px}footer{border-top:1px solid #44544b;padding-top:16px}footer p{margin:5px 0}
"""


def publish(source, dest, mode):
    proof=(source/"done").read_text().strip()
    mod=next(p for p in (source/"host/mods").glob("salasasa-for-minecraft-*.jar") if "client-test" not in p.name)
    sha=hashlib.file_digest(mod.open("rb"),"sha256").hexdigest()
    if mode=="table":
        room=(source/"published").read_text().strip()
        assert room.startswith("room_id=") and "target=" in proof
    rows=TABLE if mode=="table" else LIBRARY
    if not all((source/(key+".png")).is_file() for key,_,_ in rows):raise RuntimeError("Required native frame missing")
    dest.mkdir(parents=True,exist_ok=True)
    items=[];nav=[]
    for key,title,desc in rows:
        file=key+".png"
        shutil.copy2(source/file,dest/file)
        nav.append(f'<a href="#{key}">{escape(title)}</a>')
        items.append(f'<figure id="{key}"><figcaption><h2>{escape(title)}</h2><p>{escape(desc)}</p></figcaption><a href="{file}"><img src="{file}" alt="{escape(title)}" loading="lazy"></a></figure>')
    title="牌桌浮字、在线身份与实时观战" if mode=="table" else "大厅匹配、牌谱与延时观战"
    related=(('<a href="../salasasa/46-transfer-host.mp4">转让房主</a> · <a href="../salasasa/23-mixed-stand.mp4">多人起立和重坐</a> · '
              '<a href="../salasasa/21-waiting-seat-swap.mp4">等待室换位</a> · <a href="../salasasa/22-gb-wind-change.mp4">国标跨圈换位</a>') if mode=="table" else '<a href="../table-status/index.html">桌边实时观战</a>')
    footer=('历史实拍使用早期版本。' if mode=="table" else '')+' '+related
    version=mod.stem.removeprefix("salasasa-for-minecraft-")
    page=f'''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>{title}</title><style>{CSS}</style><main><header><h1>{title}</h1><p>Minecraft {escape(version)} · 本机隔离 Salasasa 服务 · 点击图片可看原始画面</p></header><nav>{''.join(nav)}</nav>{''.join(items)}<footer><p>{footer}</p><p><a href="verification.json">查看本次运行核验</a> · <a href="../index.html">返回录像目录</a></p></footer></main></html>'''
    (dest/"index.html").write_text(page,encoding="utf8")
    evidence=dict(minecraft_mod=version,sha256=sha,source_directory=source.name,images=[r[0]+".png" for r in rows],outcome=proof)
    if mode=="table":evidence["publication"]=room
    (dest/"verification.json").write_text(json.dumps(evidence,ensure_ascii=False,indent=2),encoding="utf8")


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode",choices=("table","library"));parser.add_argument("source",type=Path);parser.add_argument("destination",type=Path)
    args=parser.parse_args();publish(args.source,args.destination,args.mode)
