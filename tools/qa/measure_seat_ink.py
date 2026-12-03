"""Audit native 1280x800, GUI-scale-2 scheme-one screenshots by their rendered foreground pixels."""
import argparse
import json
from pathlib import Path
from shutil import copy2

import numpy as np
from PIL import Image


WINDS = ("south", "west", "north", "east")
CARD = (42, 64, 77)
NORMAL = (215, 225, 232)
EAST = (255, 103, 103)
NAME = (237, 242, 244)
CROWN = ((255, 220, 120), (228, 167, 53), (145, 105, 31))


def mask(rgb, *colors):
    return np.logical_or.reduce([np.max(abs(rgb.astype(int) - color), axis=2) <= 3 for color in colors])


def vertical_ink(binary):
    ys, _ = np.where(binary)
    assert len(ys), "Missing expected foreground glyphs"
    return [int(ys.min()), int(binary.shape[0] - 1 - ys.max())]


def seat_rectangles(rgb):
    """Discover the rendered nameplate edges, independently from the Java layout math."""
    background = (rgb == CARD).all(axis=2)
    ys = np.flatnonzero(background.sum(axis=1) > 140)
    cards = []
    for rows in np.split(ys, np.flatnonzero(np.diff(ys) > 1) + 1):
        xs = np.flatnonzero(background[rows].any(axis=0))
        for cols in np.split(xs, np.flatnonzero(np.diff(xs) > 1) + 1):
            if len(cols) > 140:
                cards.append((int(cols[0]),int(rows[0]),len(cols),len(rows)))
    assert len(cards) == 4 and all(c[3] == 32 for c in cards), cards
    north,west,east,south = cards
    assert north[0] == south[0] and west[1] == east[1] and west[0] < north[0] < east[0],cards
    return dict(zip(WINDS,(south,west,north,east)))


def header(rgb, cards):
    left, top = cards["west"][0] - 20, cards["north"][1] - 78
    header = rgb[top:top+70, left:left+320]
    ys, xs = np.where(mask(header, (255, 165, 0)))
    account = rgb[top+20:top+62, cards["east"][0]+150:cards["east"][0]+cards["east"][2]]
    label_ys, _ = np.where(mask(account, (252, 252, 252)))
    report = {"brand_left":int(xs.min()), "brand_top":int(ys.min()),
              "brand_first_ink_y":int(top+ys.min()), "login_first_ink_y":int(top+20+label_ys.min())}
    assert report["brand_left"] == report["brand_top"] == 34, report
    assert report["brand_first_ink_y"] == report["login_first_ink_y"], report
    return report


def audit(path, occupied):
    rgb=np.asarray(Image.open(path).convert("RGB"))
    assert rgb.shape == (800, 1280, 3)
    cards = seat_rectangles(rgb)
    report={"header":header(rgb,cards), "card_rectangles":cards, "seats":{}}
    for wind, (x,y,w,h) in cards.items():
        card = rgb[y:y+h, x:x+w]
        colors = [EAST if wind == "east" else NORMAL]
        if wind == occupied:
            rows = {"direction":vertical_ink(mask(card,*colors)), "player_name":vertical_ink(mask(card,NAME)),
                    "crown":vertical_ink(mask(card,*CROWN))}
        else:
            # Each direction token precedes the centred ID with a four-GUI-pixel gap.
            group=mask(card,*colors,NORMAL)
            xs=np.flatnonzero(np.any(group,axis=0))
            gaps=np.diff(xs)
            boundary=int(xs[np.argmax(gaps)]+max(gaps)//2)
            assert max(gaps)>=8,(wind,path)
            rows={"direction":vertical_ink(group[:,:boundary]),"empty":vertical_ink(group[:,boundary:]),
                  "direction_and_empty":vertical_ink(group)}
        for value in rows.values():assert abs(value[0]-value[1])<=2,(path,wind,value)
        report["seats"][wind]=rows
    return report


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("screenshots",type=Path)
    parser.add_argument("output",type=Path)
    args=parser.parse_args()
    args.output.mkdir(parents=True,exist_ok=True)
    metrics={"resolution":[1280,800], "gui_scale":2, "unit":"physical pixels",
             "vertical_measurements":"[top inset, bottom inset] in physical pixels inside the 32-pixel nameplate",
             "images":{}}
    for lang in ("zh","en"):
        for direction in WINDS:
            key=f"card-{lang}-{direction}"
            path=next(args.screenshots.glob(f"*l10n-{key}.png"))
            metrics["images"][key]=audit(path,direction)
            copy2(path,args.output/(key+".png"))
    (args.output/"seat-metrics.json").write_text(json.dumps(metrics,indent=2)+"\n",encoding="utf8")
    first=metrics["images"]["card-zh-south"]
    print(first["header"])
    for lang in ("zh","en"):
        for wind in WINDS:
            seat=metrics["images"][f"card-{lang}-{wind}"]["seats"][wind]
            print(lang,wind,seat)


if __name__ == "__main__":
    main()
