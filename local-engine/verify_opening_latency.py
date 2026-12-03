"""Measure first hand and three unassisted bot discards through the released JSONL process."""
import argparse
import json
import os
from pathlib import Path
import queue
import subprocess
import threading
import time
import uuid


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("runtime", type=Path)
    cli.add_argument("--host", type=Path, default=Path(__file__).with_name("host.py"))
    cli.add_argument("--bytecode", action="store_true")
    cli.add_argument("--require-before-timeout", action="store_true",
                     help="Fail unless all three bot decisions arrive before a single native 20 + 5 s timeout.")
    cli.add_argument("--disconnect-after-board", action="store_true")
    cli.add_argument("--preset", default="beginner")
    cli.add_argument("--bot-speed", choices=("instant", "fast", "medium", "slow"), default="fast")
    cli.add_argument("--smoke", action="store_true", help="Complete any mandatory opening selection and observe a native bot discard.")
    args = cli.parse_args()
    cmd = [str(args.runtime.resolve() / 'python.exe')]
    if not args.bytecode:
        cmd.append('-B')
    cmd += ['-u', str(args.host.resolve()), str(args.runtime.resolve() / 'engine')]
    start = time.monotonic()
    elapsed = lambda: round((time.monotonic() - start) * 1000)
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
                            encoding='utf8', env=os.environ.copy())
    packets = queue.Queue()
    def read():
        for line in proc.stdout:
            packets.put(json.loads(line))
        packets.put(None)
    threading.Thread(target=read, daemon=True).start()
    seats = [{"uuid": str(uuid.uuid4()), "name": f"chair-{3-i}"} for i in range(4)]
    for slot, kind in enumerate((3, 2, 0)):
        seats[slot]['bot'] = kind
    order = []
    result = {'popen_ms': elapsed()}
    seen = set()
    hand = []
    try:
        proc.stdin.write(json.dumps(dict(op='start', players=seats, preset=args.preset, options={
            'random_seed': format(20261206, '064x'), 'bot_speed':args.bot_speed}))+'\n')
        proc.stdin.flush()
        while True:
            e = packets.get(timeout=60)
            if e and e['event'] == 'ended' and args.disconnect_after_board:
                print('all humans left, rules ended at', elapsed(), 'ms',flush=True)
                break
            if e is None or e['event'] in ('failed','ended','rejected'):
                raise RuntimeError(e)
            if e['event'] == 'started':
                result['rules_started_ms'] = elapsed()
                print('rules_started_ms',result['rules_started_ms'],flush=True)
            elif e['event'] == 'seating':
                order = e['players']
            elif e['event'] == 'packet':
                p=e['packet']
                if 'game_info' in p:
                    views = p['game_info']['players_info']
                    hand = next((v['hand_tiles'] for v in views if v.get('hand_tiles')), [])
                    if 'first_board_ms' not in result:
                        result['first_board_ms'] = elapsed()
                        print('first_board_ms',result['first_board_ms'],flush=True)
                        if args.disconnect_after_board:
                            proc.stdin.write(json.dumps({'op':'disconnect','player':seats[3]['uuid']})+'\n')
                            proc.stdin.flush()
                a=p.get('do_action_info',{})
                if 'cut_tile' in a:
                    actor = a['action_player']
                    if args.smoke:
                        identity = order[actor]
                        seat = next(x for x in seats if x['uuid'] == identity)
                        assert 'bot' in seat, (actor, seat)
                        print(args.preset, 'native bot', seat['bot'], 'discard', a['cut_tile'], 'ms', elapsed(),flush=True)
                        break
                    assert order[actor] == seats[actor]['uuid'] and actor < 3
                    seen.add(actor)
                    result.setdefault(f'bot_type_{seats[actor]["bot"]}_discard_ms',elapsed())
                    print('discard',actor,elapsed(),flush=True)
                h=p.get('ask_hand_action_info',{})
                if args.smoke and ('dingque' in h.get('action_list',[]) or 'xueliu_exchange_three' in h.get('action_list',[])):
                    op = h['action_list'][0]
                    command = dict(type='gamestate/GB/send_action', gamestate_id=p['gamestate_id'],
                                   action_tick=h['action_tick'], action=op)
                    suits = {s:[t for t in hand if t//10 == s] for s in (1,2,3)}
                    if op == 'dingque':
                        command['targetTile'] = min(suits, key=lambda s:len(suits[s]))
                    else:
                        command['selectedTiles'] = min((ts for ts in suits.values() if len(ts)>=3),key=len)[:3]
                    proc.stdin.write(json.dumps(dict(op='action', player=seats[3]['uuid'], packet=command))+'\n')
                    proc.stdin.flush()
                if 'cut' in h.get('action_list',[]):
                    assert seen == {0,1,2}
                    result['human_enabled_ms'] = elapsed()
                    if args.require_before_timeout:
                        assert result['human_enabled_ms'] - result['first_board_ms'] < 25000, result
                    print(json.dumps(result), flush=True)
                    break
    finally:
        if proc.poll() is None:
            proc.stdin.write('{"op":"close"}\n')
            proc.stdin.flush()
            proc.wait(timeout=15)


if __name__ == "__main__":
    main()
