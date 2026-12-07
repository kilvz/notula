#!/usr/bin/env python3
"""Render ikon 512x512 dan feature graphic 1024x500 untuk listing Play Store,
dari vektor launcher asli (drawable/ic_launcher_foreground/background.xml).
Keluaran: play/graphics/icon-512.png, play/graphics/feature-graphic-1024x500.png
"""

import os

from PIL import Image, ImageDraw, ImageFont

OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "play", "graphics")
FONT_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
FONT_REG = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"

BG_TOP = (0x19, 0x1A, 0x2E)
BG_BOTTOM = (0x0B, 0x0B, 0x12)
RING = (0x7C, 0x5C, 0xFF)
# (x, y_top, x_w=4, y_bottom, warna) dalam viewport 108
BARS = [
    (36, 44, 64, (0x8C, 0x6C, 0xFF)),
    (44, 38, 70, (0x9D, 0x7C, 0xFF)),
    (52, 32, 76, (0xB0, 0x8C, 0xFF)),
    (60, 40, 68, (0xC9, 0xA7, 0xFF)),
    (68, 47, 61, (0x6E, 0xE7, 0xC8)),
]


def gradient(size, top=BG_TOP, bottom=BG_BOTTOM):
    small = Image.new("RGB", (2, 2))
    small.putpixel((0, 0), top)
    small.putpixel((1, 0), bottom)
    small.putpixel((0, 1), bottom)
    small.putpixel((1, 1), bottom)
    return small.resize((size, size), Image.BICUBIC).convert("RGBA")


def render_icon(size=512):
    ss = 4
    s = size * ss
    img = gradient(s)
    draw = ImageDraw.Draw(img)
    k = s / 108.0

    # Cincin violet (donut: luar r=34 tengah 54,54; dalam r=28)
    ring_layer = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    rd = ImageDraw.Draw(ring_layer)
    rd.ellipse([(54 - 34) * k, (54 - 34) * k, (54 + 34) * k, (54 + 34) * k], fill=RING + (255,))
    rd.ellipse([(54 - 28) * k, (54 - 28) * k, (54 + 28) * k, (54 + 28) * k], fill=(0, 0, 0, 0))
    img.alpha_composite(ring_layer)

    for (x, y0, y1, color) in BARS:
        draw.rounded_rectangle(
            [x * k, y0 * k, (x + 4) * k, y1 * k], radius=2 * k, fill=color + (255,)
        )
    return img.resize((size, size), Image.LANCZOS)


def rounded_mask(size, radius):
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    return mask


def feature_graphic():
    w, h = 1024, 500
    img = Image.new("RGBA", (w, h))
    grad = gradient(max(w, h)).resize((w, h), Image.BICUBIC)
    img.alpha_composite(grad)

    icon = render_icon(640).resize((320, 320), Image.LANCZOS)
    img.paste(icon, (64, 90), rounded_mask(320, 72))

    draw = ImageDraw.Draw(img)
    title_font = ImageFont.truetype(FONT_BOLD, 96)
    sub_font = ImageFont.truetype(FONT_REG, 36)
    chip_font = ImageFont.truetype(FONT_BOLD, 24)
    draw.text((432, 128), "Notula", font=title_font, fill=(244, 243, 250, 255))
    draw.text(
        (436, 252),
        "Suara jadi teks, langsung.",
        font=sub_font,
        fill=(0x6E, 0xE7, 0xC8, 255),
    )
    chips = ["Mikrofon", "Suara aplikasi", "File audio"]
    x = 436
    for label in chips:
        tw = draw.textlength(label, font=chip_font)
        box_w = int(tw + 36)
        draw.rounded_rectangle(
            [x, 330, x + box_w, 382],
            radius=26,
            fill=(26, 26, 40, 255),
            outline=(42, 42, 61, 255),
            width=2,
        )
        draw.text((x + 18, 342), label, font=chip_font, fill=(163, 162, 186, 255))
        x += box_w + 16
    return img.convert("RGB")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    icon_path = os.path.join(OUT_DIR, "icon-512.png")
    fg_path = os.path.join(OUT_DIR, "feature-graphic-1024x500.png")
    render_icon(512).convert("RGB").save(icon_path)
    feature_graphic().save(fg_path)
    print("written:", icon_path, os.path.getsize(icon_path), "bytes")
    print("written:", fg_path, os.path.getsize(fg_path), "bytes")


if __name__ == "__main__":
    main()
