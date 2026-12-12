#!/usr/bin/env python3
"""Regenerate every launcher, splash, notification and favicon asset from logo/knight.svg."""

import io
import json
import re
from pathlib import Path

import cairosvg
from PIL import Image

BEARD_TOKEN = '#808080'
ROOT = Path(__file__).resolve().parent.parent
MASTER = ROOT / 'logo' / 'knight.svg'
RES = ROOT / 'android/app/src/main/res'
WWW = ROOT / 'www'
IOS_ICONS = ROOT / 'ios/App/App/Assets.xcassets/AppIcon.appiconset'

VIEWBOX = (-0.5, -0.5, 51, 51)
SHAPE = '#000000'
BEARD = '#8a8a8a'
NIGHT_BEARD = '#b4b4b4'
CUT = '#ffffff'

DENSITIES = {'mdpi': 1, 'hdpi': 1.5, 'xhdpi': 2, 'xxhdpi': 3, 'xxxhdpi': 4}
SPLASH_SIZES = {'ldpi': 150, 'mdpi': 200, 'hdpi': 300, 'xhdpi': 400,
                'xxhdpi': 600, 'xxxhdpi': 800}
STAT_SIZES = {'mdpi': 24, 'hdpi': 36, 'xhdpi': 48, 'xxhdpi': 72, 'xxxhdpi': 96}
FAVICONS = [32, 64, 128, 192]


def artwork():
    body = MASTER.read_text()
    return body[body.index('>', body.index('<svg')) + 1:body.rindex('</svg>')]


ART = artwork()


def compose(size, shape, cut, plate=None, fill=0.72, beard=None):
    _, _, w, h = VIEWBOX
    scale = size * fill / max(w, h)
    tx = (size - w * scale) / 2 - VIEWBOX[0] * scale
    ty = (size - h * scale) / 2 - VIEWBOX[1] * scale
    art = (ART.replace(SHAPE, '\0shape').replace(BEARD_TOKEN, '\0beard').replace(CUT, '\0cut')
              .replace('\0shape', shape).replace('\0beard', beard or shape)
              .replace('\0cut', cut))

    if plate == 'rounded':
        inset, radius = size * 0.03, size * 0.21
        back = (f'<rect x="{inset}" y="{inset}" width="{size - 2 * inset}" '
                f'height="{size - 2 * inset}" rx="{radius}" fill="#ffffff"/>')
    elif plate == 'circle':
        back = f'<circle cx="{size / 2}" cy="{size / 2}" r="{size * 0.48}" fill="#ffffff"/>'
    elif plate == 'square':
        back = f'<rect width="{size}" height="{size}" fill="#ffffff"/>'
    else:
        back = ''

    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {size} {size}" '
            f'width="{size}" height="{size}">{back}'
            f'<g transform="translate({tx},{ty}) scale({scale})">{art}</g></svg>')


def write(path, svg, size):
    path.parent.mkdir(parents=True, exist_ok=True)
    cairosvg.svg2png(bytestring=svg.encode(), write_to=str(path),
                     output_width=size, output_height=size)
    print(path.relative_to(ROOT))


def launcher_icons():
    for density, factor in DENSITIES.items():
        out = RES / f'mipmap-{density}'
        legacy = int(48 * factor)
        write(out / 'ic_launcher.png',
              compose(legacy, SHAPE, CUT, plate='rounded', fill=0.62, beard=BEARD), legacy)
        write(out / 'ic_launcher_round.png',
              compose(legacy, SHAPE, CUT, plate='circle', fill=0.60, beard=BEARD), legacy)
        adaptive = int(108 * factor)
        write(out / 'ic_launcher_foreground.png',
              compose(adaptive, SHAPE, CUT, fill=0.60, beard=BEARD), adaptive)


def splash_logos():
    for density, size in SPLASH_SIZES.items():
        write(RES / f'drawable-{density}' / 'logo.png',
              compose(size, SHAPE, CUT, fill=0.92, beard=BEARD), size)
        write(RES / f'drawable-night-{density}' / 'logo.png',
              compose(size, '#ffffff', '#000000', fill=0.92, beard=NIGHT_BEARD), size)


def notification_icons():
    for density, size in STAT_SIZES.items():
        write(RES / f'drawable-{density}' / 'ic_stat_lichess.png',
              compose(size, '#ffffff', 'none', fill=0.88), size)


def favicons():
    for size in FAVICONS:
        write(WWW / f'lichess-favicon-{size}.png',
              compose(size, SHAPE, CUT, fill=0.92, beard=BEARD), size)
    png = cairosvg.svg2png(bytestring=compose(64, SHAPE, 'none', fill=0.92).encode(),
                           output_width=64, output_height=64)
    Image.open(io.BytesIO(png)).convert('RGBA').save(
        WWW / 'favicon.ico', sizes=[(16, 16), (32, 32), (48, 48)])
    print((WWW / 'favicon.ico').relative_to(ROOT))


def ios_icons():
    contents = json.loads((IOS_ICONS / 'Contents.json').read_text())
    for image in contents['images']:
        name = image.get('filename')
        if not name:
            continue
        base = float(image['size'].split('x')[0])
        size = int(round(base * float(image['scale'].rstrip('x'))))
        write(IOS_ICONS / name,
              compose(size, SHAPE, CUT, plate='square', fill=0.68, beard=BEARD), size)


def vector(color, beard, size, viewport, scale, tx, ty):
    paths = ''
    for group, body in re.findall(r'<g fill="(#\w+)"(.*?)</g>', ART, re.S):
        tint = beard if group == BEARD_TOKEN else color
        for d in re.findall(r'<path d="(.*?)"', body, re.S):
            paths += (f'        <path android:fillColor="{tint}" android:strokeColor="{tint}"\n'
                      f'            android:strokeWidth="1" android:strokeLineJoin="round"\n'
                      f'            android:pathData="{' '.join(d.split())}"/>\n')
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size}dp"\n'
            f'    android:height="{size}dp"\n'
            f'    android:viewportWidth="{viewport}"\n'
            f'    android:viewportHeight="{viewport}">\n'
            f'    <group android:scaleX="{scale}" android:scaleY="{scale}"\n'
            f'        android:translateX="{tx}" android:translateY="{ty}">\n'
            f'{paths}'
            f'    </group>\n'
            f'</vector>\n')


def vector_logos():
    x, y, w, h = VIEWBOX
    adaptive = round(108 * 0.60 / max(w, h), 4)
    ax = round((108 - w * adaptive) / 2 - x * adaptive, 2)
    ay = round((108 - h * adaptive) / 2 - y * adaptive, 2)
    splash = round(200 * 0.92 / max(w, h), 4)
    sx = round((200 - w * splash) / 2 - x * splash, 2)
    sy = round((200 - h * splash) / 2 - y * splash, 2)

    for target, color, tint in (
            (RES / 'drawable/vector_logo.xml', '#000000', BEARD),
            (RES / 'drawable-night/vector_logo.xml', '@color/white', NIGHT_BEARD)):
        target.write_text(vector(color, tint, 200, 200, splash, sx, sy))
        print(target.relative_to(ROOT))

    target = RES / 'drawable/ic_launcher_foreground.xml'
    target.write_text(vector('#000000', BEARD, 108, 108, adaptive, ax, ay))
    print(target.relative_to(ROOT))

    target = RES / 'drawable/ic_launcher_monochrome.xml'
    target.write_text(vector('#000000', '#000000', 108, 108, adaptive, ax, ay))
    print(target.relative_to(ROOT))


launcher_icons()
splash_logos()
notification_icons()
favicons()
ios_icons()
vector_logos()
