#!/usr/bin/env python3
"""Build the Java 1.21.11 client pack from the same item IDs the plugin loads."""

import argparse
import csv
import hashlib
import io
import json
import random
import zipfile
from pathlib import Path

from PIL import Image, ImageColor, ImageDraw

NAMESPACE = "townyeconomylaw"
ROOT = Path(__file__).resolve().parents[1]
MANIFESTS = ROOT / "src/main/resources/pack"
SIZE = 64
ICON_UNITS = 32
LIGHT = (247, 227, 185)
GREEN = (89, 150, 65)
RED = (184, 57, 54)


def tint(color, amount):
    return tuple(max(0, min(255, int(channel + amount))) for channel in color)


def darken(color, factor=0.62):
    return tuple(int(channel * factor) for channel in color)


def png(image):
    output = io.BytesIO()
    image.save(output, "PNG", optimize=True)
    return output.getvalue()


def silhouette(draw, method, bounds, color, width=1):
    method(bounds, fill=color, outline=darken(color), width=width)


def tile(palette, style, rng):
    """Four shaded 32-pixel material panels with independent face UVs."""
    image = Image.new("RGBA", (SIZE, SIZE))
    side = SIZE // 2
    wood = style in ("sanpo", "box", "torii", "shrine", "hokora", "offering_box", "plaque", "conifer")
    metal = style in ("bell", "brazier", "tool", "lantern")
    food = style in ("grain", "powder", "vegetable", "fruit", "noodle", "sweet", "bread", "bowl", "soup", "fish")
    for slot, color in enumerate(palette):
        offset_x, offset_y = slot % 2 * side, slot // 2 * side
        for y in range(side):
            for x in range(side):
                bevel = (13 if y < 2 else -17 if y >= side - 2 else 0) + (6 if x < 2 else -8 if x >= side - 2 else 0)
                grain = rng.randint(-5, 5) + (side // 2 - y) // 2
                if wood:
                    grain += (9 if (x + y // 9) % 7 == 0 else -7 if (x + y // 6) % 11 == 0 else 0)
                    if 3 < x < side - 4 and y in (9, 21) and (x + 2 * slot) % 8 < 4:
                        grain += 8
                elif metal:
                    grain += 16 if abs(x - y - slot * 4) < 2 else -6 if (x + y * 2) % 11 == 0 else 0
                elif food:
                    grain += 13 if (x * 11 + y * 17 + slot * 3) % 37 == 0 else 0
                elif (x * 3 + y * 5) % 13 == 0:
                    grain += 6
                image.putpixel((offset_x + x, offset_y + y), tint(color, bevel + grain) + (255,))
    return image


class IconBrush:
    def __init__(self, image):
        self.draw = ImageDraw.Draw(image)
        self.scale = image.width / ICON_UNITS

    def coordinates(self, values):
        return tuple(round(value * self.scale) for value in values)

    def width(self, value):
        return max(1, round(value * self.scale))

    def line(self, points, fill, width=1):
        self.draw.line(self.coordinates(points), fill=fill, width=self.width(width))

    def ellipse(self, bounds, fill=None, outline=None, width=1):
        self.draw.ellipse(self.coordinates(bounds), fill=fill, outline=outline, width=self.width(width))

    def rectangle(self, bounds, fill=None, outline=None, width=1):
        self.draw.rectangle(self.coordinates(bounds), fill=fill, outline=outline, width=self.width(width))

    def polygon(self, points, fill, outline):
        self.draw.polygon([self.coordinates(point) for point in points], fill=fill, outline=outline)

    def point(self, position, fill):
        self.draw.point(self.coordinates(position), fill=fill)


def icon(style, color, item_id, rng):
    image = Image.new("RGBA", (SIZE, SIZE))
    draw = IconBrush(image)
    shade = darken(color)
    gloss = tint(color, 45)

    def ellipse(box, fill=color):
        silhouette(draw, draw.ellipse, box, fill)

    def brick(box, fill=color):
        silhouette(draw, draw.rectangle, box, fill)

    def polygon(points, fill=color):
        draw.polygon(points, fill=fill, outline=darken(fill))

    if style in ("bowl", "soup", "cup", "bento"):
        if style == "bento":
            brick((3, 8, 29, 24), color)
            brick((5, 10, 27, 20), (73, 42, 32))
            for i, food in enumerate((LIGHT, GREEN, RED, (222, 144, 70), color, LIGHT)):
                x, y = 6 + (i % 3) * 7, 11 + (i // 3) * 5
                brick((x, y, x + 5, y + 3), food)
        elif style == "cup":
            ellipse((23, 12, 30, 20), color)
            draw.ellipse((25, 14, 28, 18), fill=(0, 0, 0, 0))
            polygon([(7, 11), (25, 11), (22, 26), (10, 26)], color)
            ellipse((7, 7, 25, 14), gloss)
            ellipse((9, 9, 23, 13), darken(color, .74))
        else:
            polygon([(3, 13), (29, 13), (25, 24), (21, 27), (11, 27), (7, 24)], (64, 82, 91))
            ellipse((2, 7, 30, 19), LIGHT)
            ellipse((4, 9, 28, 18), color)
            garnish = GREEN if "matcha" not in item_id else LIGHT
            for _ in range(11):
                x, y = rng.randint(7, 24), rng.randint(11, 15)
                draw.point((x, y), fill=rng.choice((garnish, gloss, LIGHT)))
            if "tsukimi" in item_id:
                ellipse((16, 10, 23, 16), (243, 232, 195))
                ellipse((18, 11, 21, 14), (239, 160, 40))
            draw.line((24, 2, 18, 12), fill=shade, width=2)
            draw.line((28, 3, 22, 12), fill=gloss, width=2)
    elif style == "bottle":
        polygon([(12, 7), (20, 7), (20, 11), (25, 15), (25, 27), (7, 27), (7, 15), (12, 11)], color)
        brick((12, 4, 20, 8), LIGHT)
        brick((9, 17, 23, 22), LIGHT)
        draw.line((11, 24, 11, 15), fill=gloss)
        brick((14, 18, 19, 21), shade)
    elif style in ("seed", "grain", "powder"):
        ellipse((4, 17, 28, 26), (143, 102, 74))
        for _ in range(19):
            x, y = rng.randint(7, 24), rng.randint(8, 20)
            ellipse((x, y, x + 3, y + 2), rng.choice((color, gloss, shade)))
    elif style in ("leaf", "vegetable", "fruit"):
        if "grape" in item_id or "muscat" in item_id:
            for x, y in ((8, 9), (15, 8), (21, 12), (11, 15), (17, 16), (14, 22)):
                ellipse((x, y, x + 7, y + 7), color)
        elif any(word in item_id for word in ("corn", "cucumber", "leek", "lotus", "yam")):
            polygon([(6, 23), (12, 10), (21, 5), (27, 10), (24, 19), (12, 27)], color)
            for i in range(4):
                draw.line((12 + i * 2, 22 - i * 2, 17 + i, 18 - i * 2), fill=gloss, width=2)
        elif style == "leaf":
            polygon([(5, 23), (9, 12), (19, 6), (27, 6), (24, 18), (15, 26)], color)
            draw.line((7, 24, 23, 9), fill=gloss, width=2)
        else:
            ellipse((6, 8, 26, 27), color)
            ellipse((10, 11, 15, 14), gloss)
        polygon([(13, 8), (15, 5), (24, 3), (21, 8), (16, 11)], GREEN)
    elif style in ("noodle", "block", "bread", "sweet", "meat", "fish"):
        if style == "fish":
            polygon([(3, 16), (10, 10), (22, 11), (28, 7), (27, 23), (21, 19), (9, 22)], color)
            draw.line((9, 17, 23, 14), fill=gloss, width=2)
            draw.point((7, 15), fill=(27, 34, 41))
        elif "dango" in item_id:
            draw.line((5, 26, 27, 5), fill=(151, 106, 55), width=3)
            for x, y, ball in [(9, 22, GREEN), (15, 16, LIGHT), (21, 10, (230, 153, 169))]:
                ellipse((x - 4, y - 4, x + 4, y + 4), ball if item_id == "three_color_dango" else color)
        elif style in ("block", "noodle") or any(part in item_id for part in ("cake", "tart", "tofu")):
            polygon([(5, 13), (14, 7), (27, 11), (19, 17)], gloss)
            polygon([(5, 13), (19, 17), (19, 25), (5, 21)], color)
            polygon([(19, 17), (27, 11), (27, 19), (19, 25)], shade)
            for y in (17, 20):
                draw.line((7, y, 17, y + 3), fill=gloss)
        else:
            ellipse((5, 8, 27, 25), color)
            for _ in range(7):
                x, y = rng.randint(10, 22), rng.randint(12, 20)
                draw.rectangle((x, y, x + 1, y + 1), fill=rng.choice((shade, gloss)))
    elif style == "pass":
        brick((5, 6, 27, 26), color)
        brick((7, 7, 13, 24), LIGHT)
        brick((15, 7, 25, 24), (235, 221, 191))
        draw.line((14, 8, 14, 24), fill=shade)
        draw.ellipse((17, 10, 23, 16), outline=RED, width=2)
        draw.line((17, 20, 23, 20), fill=shade)
    elif style == "ticket":
        polygon([(3, 10), (29, 8), (29, 13), (26, 14), (26, 17), (29, 18), (29, 23),
                 (3, 25), (3, 20), (6, 19), (6, 16), (3, 15)], color)
        draw.line((9, 11, 9, 23), fill=shade)
        draw.line((12, 13, 24, 12), fill=gloss, width=2)
        draw.line((12, 20, 22, 19), fill=shade, width=2)
    elif item_id in ("pochi_bag", "pochi_bag_filled"):
        cream, gold, indigo = (252, 235, 209), (202, 157, 67), (65, 53, 61)
        brick((8, 3, 24, 29), color)
        brick((9, 4, 23, 27), cream)
        polygon([(9, 4), (23, 4), (23, 7), (16, 10), (9, 7)], (229, 198, 155))
        draw.line((9.5, 5, 22.5, 5), fill=gold, width=.5)
        for x in (11, 21):
            draw.line((x, 11, x, 23), fill=(231, 206, 169), width=.5)
        for y in (12, 14, 16):
            draw.line((14, y, 18, y), fill=indigo, width=.5)
        draw.line((16, 12, 16, 16), fill=indigo, width=.5)
        draw.point((17.5, 15), fill=indigo)
        draw.line((9, 21, 23, 21), fill=RED, width=1)
        ellipse((12.5, 19, 16, 22), gold)
        ellipse((16, 19, 19.5, 22), RED)
        draw.line((15, 22, 13, 25, 12, 25), fill=RED, width=.75)
        draw.line((17, 22, 19, 25, 20, 25), fill=gold, width=.75)
        if item_id.endswith("_filled"):
            brick((20, 8, 22, 10), RED)
    elif style == "fox_bib":
        draw.line((11, 11, 9, 5, 6, 3), fill=LIGHT, width=1.5)
        draw.line((21, 11, 23, 5, 26, 3), fill=LIGHT, width=1.5)
        polygon([(8, 8), (12, 8), (16, 11), (20, 8), (24, 8),
                 (25, 20), (21, 26), (16, 29), (11, 26), (7, 20)], color)
        draw.line((9, 12, 9, 19, 12, 24, 16, 27, 20, 24, 23, 19, 23, 12), fill=gloss, width=.75)
        for x, y in [(16, 16), (13.5, 19), (18.5, 19)]:
            polygon([(x, y - 1.5), (x + 1.5, y), (x, y + 1.5), (x - 1.5, y)], LIGHT)
    elif style == "tail_braid":
        for path in [(5, 7, 9, 8, 14, 12, 19, 17, 23, 22, 25, 26),
                     (6, 5, 11, 7, 17, 12, 20, 17, 23, 20, 26, 24)]:
            draw.line(path, fill=shade, width=4)
            draw.line(path, fill=color, width=2.5)
        for x, y in [(8, 7), (11, 9), (14, 11), (17, 14), (20, 17), (22, 20)]:
            draw.line((x, y + 1.5, x + 2.5, y - .5), fill=gloss, width=.75)
        draw.line((22, 23, 26, 20), fill=RED, width=2)
        draw.line((24, 24, 23, 28), fill=RED, width=1)
        draw.line((25, 23, 28, 26), fill=RED, width=1)
    elif style in ("postcard", "envelope", "plaque"):
        polygon([(4, 10), (27, 7), (29, 23), (6, 26)], color)
        draw.line((7, 12, 16, 18, 25, 10), fill=gloss)
        brick((19, 16, 24, 20), RED)
        draw.line((8, 21, 15, 20), fill=shade)
    elif style in ("tool", "rope", "bag"):
        if style == "tool" and any(s in item_id for s in ("knife", "mallet", "pestle")):
            draw.line((6, 27, 22, 10), fill=(142, 89, 52), width=5)
            polygon([(15, 13), (23, 4), (28, 5), (23, 15)], color)
        elif item_id == "frying_pan":
            draw.line((20, 15, 29, 10), fill=shade, width=2)
            ellipse((3, 13, 23, 20), color)
            ellipse((4, 12, 22, 18), gloss)
            ellipse((5, 13, 21, 17), shade)
            draw.line((6, 14, 12, 13.5, 17, 13.5), fill=tint(color, 27), width=.5)
            for x in (7, 10, 14, 16):
                draw.point((x, 15 + x % 2 / 2), fill=tint(color, 15))
        elif item_id in ("pot", "teapot", "mortar", "stone_mill", "barrel"):
            ellipse((5, 8, 25, 24), color)
            ellipse((6, 7, 24, 15), gloss)
            if item_id in ("frying_pan", "teapot"):
                draw.line((20, 14, 29, 8), fill=shade, width=3)
            if item_id == "teapot":
                ellipse((11, 5, 20, 10), color)
            if item_id == "barrel":
                draw.line((7, 13, 24, 13), fill=shade, width=2)
                draw.line((7, 19, 24, 19), fill=shade, width=2)
        else:
            polygon([(9, 11), (23, 11), (27, 20), (23, 27), (8, 27), (4, 20)], color)
            draw.line((8, 16, 24, 16), fill=gloss, width=2)
            brick((13, 7, 19, 11), gloss)
    else:
        brick((5, 21, 27, 26), shade)
        brick((7, 11, 12, 22), color)
        brick((20, 11, 25, 22), color)
        polygon([(3, 12), (15, 4), (29, 12), (26, 15), (6, 15)], gloss)
        brick((13, 16, 19, 21), LIGHT)
    pixels = image.load()
    for y in range(1, SIZE - 1):
        for x in range(1, SIZE - 1):
            red, green, blue, alpha = pixels[x, y]
            if alpha == 0:
                continue
            highlight = 10 if pixels[x, y - 1][3] == 0 else -9 if pixels[x, y + 1][3] == 0 else 0
            grain = rng.randint(-4, 4) + (5 if (x * 7 + y * 13) % 29 == 0 else 0)
            pixels[x, y] = tint((red, green, blue), grain + highlight) + (alpha,)
    return image


def geometry(style, item_id):
    """Cuboids are listed as x1,y1,z1,x2,y2,z2, material index."""
    shapes = {
        "kadomatsu": [(3,0,3,13,5,13,1),(4,5,5,7,13,8,0),(7,5,6,10,16,9,2),(10,5,8,13,11,11,0),(3,6,4,13,9,12,0)],
        "conifer": [(7,0,7,9,7,9,1),(3,4,3,13,8,13,0),(5,8,5,11,12,11,0),(7,12,7,9,16,9,2)],
        "sanpo": [(2,10,2,14,12,14,0),(4,2,4,12,5,12,1),(6,5,6,10,10,10,0),(3,12,3,13,13,13,2)],
        "bell": [(5,2,5,11,4,11,3),(4,4,4,12,6,12,0),(5,6,5,11,13,11,0),(7,13,7,9,16,9,2)],
        "brazier": [(4,0,4,12,7,12,0),(3,7,3,13,10,13,1),(4,10,4,12,11,12,3),(6,11,6,10,12,10,2)],
        "box": [(3,0,3,13,11,13,0),(2,10,2,14,12,14,1),(6,12,7,10,12.5,9,3)],
        "piggy_bank": [(3,3,4,13,11,12,0),(11,5,6,15,9,10,2),(4,0,5,6,4,7,1),(10,0,9,12,4,11,1),(7,11,6,9,12,10,3)],
        "torii": [(2,0,7,5,13,9,0),(11,0,7,14,13,9,0),(1,9,7,15,10,9,1),(0,13,6,16,15,10,0),(1,15,6,15,16,10,3)],
        "marker": [(4,0,5,12,2,11,3),(5,2,6,11,14,10,0),(6,4,5.8,10,12,6.1,2)],
        "pillar": [(3,0,3,13,2,13,3),(5,2,5,11,13,11,0),(4,13,4,12,15,12,2)],
        "basin": [(2,0,3,14,2,13,3),(4,2,5,12,5,11,0),(3,5,4,13,7,12,0),(4,7,5,12,7.4,11,2),(3,7,4,4,8,12,1),(12,7,4,13,8,12,1)],
        "lion": [(2,0,3,14,2,13,3),(5,2,5,11,9,12,0),(5,8,4,11,13,10,2),(6,10,2,10,12,5,0),(5,13,5,7,15,7,0),(9,13,5,11,15,7,0),(7,10,1.8,9,11,2.5,3)],
        "lantern": [(4,0,4,12,2,12,3),(7,2,7,9,9,9,0),(5,9,5,11,13,11,0),(6,10,4.8,10,12,5.1,2),(4,13,4,12,14,12,1),(6,14,6,10,16,10,0)],
        "rope": [(1,8,7,5,10,9,0),(5,7,7,11,9,9,1),(11,8,7,15,10,9,0),(4,4,7,5,8,9,2),(10,3,7,11,8,9,2)],
        "plaque": [(4,4,7,12,12,9,0),(6,12,7,10,14,9,1),(7,14,7,9,16,9,3),(5,6,6.8,11,9,7.05,2)],
        "shrine": [(1,0,1,15,2,15,3),(3,2,3,13,11,13,1),(1,11,2,15,13,14,0),(3,13,3,13,14.5,13,0),(5,14.5,4,11,16,12,3),(6,3,2,10,10,3,0),(7,6,1.8,9,8,2.1,2)],
        "hokora": [(3,0,3,13,2,13,3),(4,2,4,12,10,12,0),(3,10,3,13,11.5,13,1),(5,11.5,4,11,13,12,0),(6,3,3,10,8,4,3)],
        "offering_box": [(2,0,3,14,9,13,0),(1,9,2,15,11,14,1),(3,11,3,13,12,5,0),(3,11,7,13,12,9,0),(3,11,11,13,12,13,0)],
        "bento": [(2,1,3,14,4,13,3),(1,4,2,15,6,14,0),(3,6,4,7,7,8,2),(8,6,4,13,7,8,1),(3,6,9,13,7,12,2)],
        "bottle": [(4,1,4,12,10,12,0),(6,10,6,10,14,10,0),(5,14,5,11,16,11,2),(3.9,5,5,4.05,8,11,1)],
        "cup": [(4,1,4,12,11,12,0),(3,11,3,13,12,13,2),(12,4,6,15,9,10,1),(5,12,5,11,12.2,11,3)],
        "fish": [(3,5,6,12,10,10,0),(1,5,7,4,10,9,2),(12,4,6,15,11,10,1),(6,10,7,10,11,9,2)],
        "tool": [(3,2,7,13,5,9,1),(8,5,6,13,11,10,0),(11,10,5,14,13,11,2)],
        "bag": [(4,2,4,12,11,12,0),(5,11,5,11,13,11,1),(4,13,5,12,15,11,2)],
        "fox_bib": [(3,5,7,13,12,9,0),(5,3,7,11,5,9,0),(4,12,7,5.5,15,9,2),
                    (10.5,12,7,12,15,9,2),(6.5,6,6.8,9.5,9,7.1,2)],
        "tail_braid": [(2,12,6,6,14,9,0),(5,9,6,9,12.5,9,1),(8,7,6,11,10,9,0),
                       (10,5,6,13,8,9,1),(11,4,5.5,14,6,9.5,3),(13,2,7,15,5,9,3)],
    }
    shapes["soup"] = shapes["bowl"] = [(5,1,5,11,3,11,3),(3,3,3,13,6,13,1),(2,6,2,14,7,14,1),(3,7,3,13,7.5,13,0),(5,7.5,6,7,8,9,2),(9,7.5,5,11,8,8,2)]
    sheets = [(2,2,7,14,12,8,0),(3,3,6.9,13,11,7.1,1),(10,8,6.8,12,10,7,2)]
    for kind in ("envelope", "postcard", "ticket"):
        shapes[kind] = sheets
    shapes["pass"] = [(2,2,6,14,14,9,0),(3,3,5.8,13,13,6.5,2),(7,3,5.5,9,13,5.8,1),(10,8,5.6,12,11,5.9,3)]
    long_produce = any(word in item_id for word in ("corn", "cucumber", "leek", "lotus", "yam"))
    organic = [(4,4,4,12,11,12,0),(3,5,5,13,10,11,0),(6,11,6,9,13,9,2)]
    if long_produce:
        organic = [(5,2,5,11,14,11,0),(4,2,6,7,11,10,2),(7,14,7,9,15,9,1)]
    for kind in ("fruit", "vegetable", "leaf"):
        shapes[kind] = organic
    for kind in ("grain", "seed", "powder"):
        shapes[kind] = [(3,1,3,13,4,13,1),(4,4,4,12,6,12,0),(6,6,5,10,8,10,2)]
    layered = [(3,2,3,13,5,13,1),(3,5,3,13,8,13,0),(4,8,4,12,9.5,12,2)]
    for kind in ("block", "bread", "noodle", "meat", "sweet"):
        shapes[kind] = layered
    if "dango" in item_id:
        shapes["sweet"] = [(7,1,7,9,16,9,1),(5,5,5,11,8,11,2),(5,8,5,11,11,11,0),(5,11,5,11,14,11,3)]
    if item_id.startswith("tsukimi_"):
        shapes["bowl"] = shapes["bowl"][:4] + [(7,7.5,5,12,8.5,9,2),(8,8.5,6,11,9,8,3)]
    tools = {
        "pot": [(4,1,4,12,8,12,0),(3,8,3,13,9,13,1),(5,9,5,11,10,11,0),(7,10,7,9,11,9,2),(1,5,6,4,7,10,1),(12,5,6,15,7,10,1)],
        "frying_pan": [(3,2,3,11,2.5,13,0),(2.5,2.5,4,3,3.25,12,1),(3,2.5,2.5,11,3.25,3,1),(3,2.5,13,11,3.25,13.5,1),(11,2.5,4,11.5,3.25,12,1),(11.5,2.5,7,16,3.25,9,3)],
        "teapot": [(3,2,4,12,9,12,0),(5,9,6,10,10,10,1),(7,10,7,9,11,9,2),(12,5,7,15,7,9,0),(1,5,7,4,9,9,1)],
        "mortar": [(4,0,4,12,2,12,1),(3,2,3,13,6,13,0),(2,6,2,14,8,14,0),(4,8,4,12,8.5,12,3)],
        "stone_mill": [(2,1,2,14,4,14,3),(3,4,3,13,8,13,0),(4,8,4,12,9,12,1),(11,9,6,13,12,8,2)],
        "barrel": [(4,1,4,12,13,12,0),(3,3,3,13,5,13,3),(3,9,3,13,11,13,3),(3,13,3,13,14,13,1)],
    }
    if item_id in ("knife", "kitchen_knife"):
        shapes["tool"] = [(3,1,7,6,7,9,1),(3,7,7.6,8,15,8.4,0),(6,13,7.6,8,16,8.4,2)]
    if item_id in ("pochi_bag", "pochi_bag_filled"):
        shapes["envelope"] = [(4,1,7.25,12,15,8.75,0),(4.4,2,7.1,11.6,14,7.3,2),
                              (4.2,5,6.95,11.8,6,7.2,1),(7,4.4,6.8,9,6.7,7.05,3)]
    return tools.get(item_id, shapes[style])


def model(path, shapes):
    elements = []
    for low_x, low_y, low_z, high_x, high_y, high_z, material in shapes:
        u, v = material % 2 * 8, material // 2 * 8
        faces = {face: {"uv": [u, v, u + 8, v + 8], "texture": "#atlas"}
                 for face in ("north", "east", "south", "west", "up", "down")}
        elements.append({"from": [low_x, low_y, low_z], "to": [high_x, high_y, high_z], "faces": faces})
    return {
        "parent": "minecraft:block/block",
        "textures": {"atlas": f"{NAMESPACE}:block/{path}", "particle": f"{NAMESPACE}:block/{path}"},
        "display": {
            "gui": {"rotation": [25, 45, 0], "translation": [0, 2, 0], "scale": [.90, .90, .90]},
            "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [.55, .55, .55]},
            "fixed": {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
            "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 2.5, 0], "scale": [.60, .60, .60]},
            "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 2.5, 0], "scale": [.60, .60, .60]},
        },
        "elements": elements,
    }


def entries():
    for filename, folder, minimum in (("food.tsv", "food", 100), ("new-year.tsv", "new_year", 24)):
        with (MANIFESTS / filename).open(encoding="utf-8", newline="") as source:
            rows = [row for row in csv.reader(source, delimiter="\t") if row and not row[0].startswith("#")]
        if len(rows) < minimum:
            raise ValueError(f"Incomplete catalog {filename}: {len(rows)}")
        for item_id, _, style, color, *_ in rows:
            yield f"{folder}/{item_id}", item_id, style, ImageColor.getrgb(f"#{color}")
    yield "tour/stamp_pass", "stamp_pass", "pass", (103, 156, 150)
    yield "tour/commemorative_ticket", "commemorative_ticket", "ticket", (225, 178, 99)
    yield "new_year/pochi_bag_filled", "pochi_bag_filled", "envelope", (179, 38, 57)
    yield "fox/red_bib", "red_bib", "fox_bib", (175, 38, 52)
    yield "fox/fox_tail_braid", "fox_tail_braid", "tail_braid", (201, 157, 86)


def build(output):
    files = {}

    def save(path, content):
        if path in files:
            raise ValueError(f"Duplicate pack path {path}")
        files[path] = content if isinstance(content, bytes) else (
            json.dumps(content, ensure_ascii=False, separators=(",", ":")) + "\n"
        ).encode()

    save("pack.mcmeta", {"pack": {"description": "TownyEconomyLaw | 食・正月・観光", "min_format": [75, 0],
                                 "max_format": [75, 0], "pack_format": 75}})
    for path, item_id, style, color in entries():
        rng = random.Random(int.from_bytes(hashlib.sha256(path.encode()).digest()[:8], "big"))
        accent = GREEN if style in ("fruit", "vegetable", "soup", "bowl", "kadomatsu") else LIGHT
        if style == "basin":
            accent = (83, 153, 189)
        palette = (color, tint(color, -23), accent, darken(color))
        if item_id == "three_color_dango":
            palette = (LIGHT, (151, 106, 55), GREEN, (230, 153, 169))
        if item_id.startswith("tsukimi_"):
            palette = (color, tint(color, -23), LIGHT, (239, 160, 40))
        if item_id in ("pochi_bag", "pochi_bag_filled"):
            palette = (color, RED, (252, 235, 209), (202, 157, 67))
        if style == "tail_braid":
            palette = (color, tint(color, 25), LIGHT, RED)
        atlas = tile(palette, style, rng)
        art = icon(style, color, item_id, rng)
        key = f"assets/{NAMESPACE}"
        save(f"{key}/textures/item/{path}.png", png(art))
        save(f"{key}/textures/block/{path}.png", png(atlas))
        save(f"{key}/models/item/{path}.json", model(path, geometry(style, item_id)))
        save(f"{key}/models/item/{path}_icon.json",
             {"parent": "minecraft:item/generated", "textures": {"layer0": f"{NAMESPACE}:item/{path}"}})
        solid = {"type": "minecraft:model", "model": f"{NAMESPACE}:item/{path}"}
        flat = {"type": "minecraft:model", "model": f"{NAMESPACE}:item/{path}_icon"}
        item_model = solid
        if not path.startswith("new_year/") or style in ("envelope", "postcard", "bag", "soup", "bento"):
            item_model = {"type": "minecraft:select", "property": "minecraft:display_context", "fallback": solid,
                          "cases": [{"when": "gui", "model": flat}]}
        save(f"{key}/items/{path}.json", {"model": item_model})
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w") as archive:
        for path, content in sorted(files.items()):
            info = zipfile.ZipInfo(path)
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, content)
    print(f"{output} ({(len(files) - 1) // 5} models, {len(files)} files)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", nargs="?", type=Path, default=ROOT / "target/towny-economy-law-resources.zip")
    build(parser.parse_args().output)
