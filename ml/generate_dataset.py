"""
Generates a diverse synthetic 64x64 chess square training dataset using clean
Staunton/modern open-source Lichess SVG sets plus procedurally rendered flat
Neo-style SVGs (matching Chess.com Neo proportions and unoutlined flat shading),
board themes, highlights, coordinate labels, and localization-offset augmentations.

Output structure matches `ml/train_chess_cnn.py`:
    ml/dataset/
      00_empty/ 01_wP/ ... 12_bK/
"""

import argparse
import io
import random
import re
import urllib.request
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter
import resvg_py

# Clean Staunton & modern 2D piece sets (excluding abstract gag sets)
PIECE_SETS = [
    "cburnett",
    "merida",
    "alpha",
    "california",
    "maestro",
    "staunty",
    "cardinal",
    "kosal",
    "fresca",
    "companion",
    "chessnut",
    "cooke",
    "gioco",
]

SVG_BASE = "https://raw.githubusercontent.com/lichess-org/lila/master/public/piece"

PIECE_TO_CLASS = {
    "wP": "01_wP",
    "wN": "02_wN",
    "wB": "03_wB",
    "wR": "04_wR",
    "wQ": "05_wQ",
    "wK": "06_wK",
    "bP": "07_bP",
    "bN": "08_bN",
    "bB": "09_bB",
    "bR": "10_bR",
    "bQ": "11_bQ",
    "bK": "12_bK",
}

# (light_rgb, dark_rgb) pairs across Chess.com, Lichess, and common web/app themes
BOARD_THEMES = [
    ((238, 238, 210), (118, 150, 86)),   # Chess.com Green (default)
    ((235, 236, 208), (115, 149, 82)),   # Chess.com Green mobile
    ((240, 217, 181), (181, 136, 99)),   # Lichess Brown
    ((236, 236, 236), (110, 140, 170)),  # Chess.com Sky / Blue
    ((235, 220, 200), (168, 118, 86)),   # Chess.com Wood / Walnut
    ((233, 233, 233), (85, 130, 100)),   # Chess.com Tournament
    ((228, 238, 242), (117, 155, 178)),  # Chess.com Icy Sea
    ((222, 227, 230), (140, 162, 173)),  # Lichess Blue
    ((236, 236, 236), (193, 193, 193)),  # Lichess IC
    ((245, 245, 245), (120, 120, 120)),  # Monochrome / Newspaper
    ((186, 186, 186), (92, 92, 92)),     # Dark Mode Slate
]

HIGHLIGHT_TINTS = [
    (246, 246, 105, 125),  # Chess.com yellow last-move
    (186, 202, 68, 120),   # Chess.com yellow-green
    (205, 210, 106, 110),  # Lichess move yellow-green
    (100, 180, 230, 95),   # Blue selection
    (220, 75, 75, 110),    # Check red
]


def build_neo_svg(piece_type: str, fill: str, shade: str, accent: str) -> str:
    """
    Clean flat-shaded modern Neo-style vector chess pieces (no thick black outer stroke,
    right-half shading, and crisp internal detail lines matching Chess.com Neo silhouettes).
    """
    clip_right = '<clipPath id="r"><rect x="50" y="0" width="50" height="100"/></clipPath>'
    if piece_type == "P":
        body = (
            '<circle cx="50" cy="29" r="12.5"/>'
            '<rect x="37" y="42" width="26" height="5" rx="2.5"/>'
            '<path d="M41 47 C41 60, 33 72, 29 79 L71 79 C67 72, 59 60, 59 47 Z"/>'
            '<rect x="24" y="79" width="52" height="8.5" rx="3"/>'
        )
        inner = ""
    elif piece_type == "R":
        body = (
            '<path d="M27 19 L36 19 L36 27 L44 27 L44 19 L56 19 L56 27 L64 27 L64 19 L73 19 '
            'L73 35 L65 41 L65 73 L74 79 L74 87.5 L26 87.5 L26 79 L35 73 L35 41 L27 35 Z"/>'
        )
        inner = (
            f'<rect x="34" y="38" width="32" height="3" fill="{accent}" opacity="0.7"/>'
            f'<rect x="33" y="72" width="34" height="3" fill="{accent}" opacity="0.7"/>'
        )
    elif piece_type == "N":
        body = (
            '<path d="M26 87.5 L26 79 L35 73 '
            'C36 62, 43 52, 49 46 C43 47, 36 51, 31 54 C27 55, 23 52, 23 47 '
            'C24 41, 32 32, 39 27 L39 17 L47 22 L54 15 L56 23 '
            'C69 27, 76 42, 74 63 L70 73 L76 79 L76 87.5 Z"/>'
        )
        inner = (
            f'<circle cx="40" cy="36" r="2.2" fill="{accent}"/>'
            f'<path d="M35 73 L68 73" stroke="{accent}" stroke-width="2.5"/>'
        )
    elif piece_type == "B":
        body = (
            '<circle cx="50" cy="17" r="5"/>'
            '<path d="M50 22 C36 33, 33 50, 39 65 L35 73 L26 79 L26 87.5 L74 87.5 '
            'L74 79 L65 73 L61 65 C67 50, 64 33, 50 22 Z"/>'
        )
        inner = (
            f'<path d="M44 43 L56 55 M56 43 L44 55" stroke="{accent}" stroke-width="3" stroke-linecap="round"/>'
            f'<rect x="35" y="69" width="30" height="3" fill="{accent}" opacity="0.8"/>'
        )
    elif piece_type == "Q":
        body = (
            '<circle cx="20" cy="27" r="4"/>'
            '<circle cx="34" cy="20" r="4"/>'
            '<circle cx="50" cy="17" r="4.2"/>'
            '<circle cx="66" cy="20" r="4"/>'
            '<circle cx="80" cy="27" r="4"/>'
            '<path d="M22 31 L34 52 L35 24 L45 50 L50 21 L55 50 L65 24 L66 52 L78 31 '
            'L70 69 L75 79 L75 87.5 L25 87.5 L25 79 L30 69 Z"/>'
        )
        inner = (
            f'<rect x="30" y="68" width="40" height="3" fill="{accent}" opacity="0.8"/>'
            f'<rect x="28" y="76" width="44" height="2.8" fill="{accent}" opacity="0.8"/>'
        )
    else:  # K
        body = (
            '<rect x="46.5" y="10" width="7" height="19" rx="1.5"/>'
            '<rect x="40.5" y="15.5" width="19" height="6.5" rx="1.5"/>'
            '<path d="M50 30 C41 30, 35 35, 34 40 C24 34, 17 42, 20 53 '
            'C22 60, 29 66, 33 70 L30 79 L24 79 L24 87.5 L76 87.5 L76 79 L70 79 L67 70 '
            'C71 66, 78 60, 80 53 C83 42, 76 34, 66 40 C65 35, 59 30, 50 30 Z"/>'
        )
        inner = (
            f'<path d="M50 34 L50 64" stroke="{accent}" stroke-width="2.5" opacity="0.7"/>'
            f'<rect x="31" y="69" width="38" height="3" fill="{accent}" opacity="0.8"/>'
            f'<rect x="28" y="76.5" width="44" height="2.8" fill="{accent}" opacity="0.8"/>'
        )

    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">'
        f'<defs>{clip_right}</defs>'
        f'<g fill="{fill}">{body}</g>'
        f'<g fill="{shade}" clip-path="url(#r)" opacity="0.45">{body}</g>'
        f'{inner}'
        f'</svg>'
    )


def render_neo_variants() -> dict[str, list[Image.Image]]:
    variants: dict[str, list[Image.Image]] = {cls: [] for cls in PIECE_TO_CLASS.values()}
    white_palettes = [
        ("#F8F8F8", "#CECECE", "#B0B0B0"),
        ("#FFFDF5", "#DCD6C8", "#A8A296"),
        ("#EFEFEF", "#C4C4C4", "#989898"),
    ]
    black_palettes = [
        ("#565352", "#353332", "#C8C6C4"),
        ("#3B3A39", "#222120", "#B8B6B4"),
        ("#4A4D52", "#2D3035", "#D0D2D6"),
    ]
    for code, cls_name in PIECE_TO_CLASS.items():
        is_white = code.startswith("w")
        ptype = code[1]
        palettes = white_palettes if is_white else black_palettes
        for fill, shade, accent in palettes:
            svg_text = build_neo_svg(ptype, fill, shade, accent)
            png_bytes = resvg_py.svg_to_bytes(svg_string=svg_text, width=128, height=128)
            variants[cls_name].append(Image.open(io.BytesIO(png_bytes)).convert("RGBA"))
    return variants


def download_svgs(svg_dir: Path) -> tuple[dict[str, list[Image.Image]], dict[str, list[Image.Image]]]:
    svg_dir.mkdir(parents=True, exist_ok=True)
    lichess_rendered: dict[str, list[Image.Image]] = {cls: [] for cls in PIECE_TO_CLASS.values()}

    for pset in PIECE_SETS:
        set_dir = svg_dir / pset
        set_dir.mkdir(parents=True, exist_ok=True)
        for code, cls_name in PIECE_TO_CLASS.items():
            svg_path = set_dir / f"{code}.svg"
            if not svg_path.exists():
                url = f"{SVG_BASE}/{pset}/{code}.svg"
                try:
                    urllib.request.urlretrieve(url, svg_path)
                except Exception as exc:
                    print(f"Warning: failed to fetch {url}: {exc}")
                    continue
            try:
                svg_text = svg_path.read_text(encoding="utf-8")
                svg_text = re.sub(r'\s(width|height)="[^"]*"', "", svg_text)
                png_bytes = resvg_py.svg_to_bytes(
                    svg_string=svg_text,
                    width=128,
                    height=128,
                )
                img = Image.open(io.BytesIO(png_bytes)).convert("RGBA")
                lichess_rendered[cls_name].append(img)
            except Exception as exc:
                print(f"Warning: failed to render {svg_path}: {exc}")

    neo_rendered = render_neo_variants()
    return lichess_rendered, neo_rendered


def make_square_bg(size: int, rng: random.Random) -> Image.Image:
    light, dark = rng.choice(BOARD_THEMES)
    is_light = rng.random() < 0.5
    base_rgb = light if is_light else dark
    opp_rgb = dark if is_light else light
    jitter = tuple(max(0, min(255, c + rng.randint(-8, 8))) for c in base_rgb)
    bg = Image.new("RGBA", (size, size), jitter + (255,))

    if rng.random() < 0.22:
        overlay = Image.new("RGBA", (size, size), rng.choice(HIGHLIGHT_TINTS))
        bg = Image.alpha_composite(bg, overlay)

    # Simulate slight 1-2px neighbor square bleed from imperfect localization
    if rng.random() < 0.25:
        draw = ImageDraw.Draw(bg)
        bleed = opp_rgb + (255,)
        edge = rng.randint(0, 3)
        t = rng.randint(1, 2)
        if edge == 0:
            draw.rectangle([0, 0, size - 1, t - 1], fill=bleed)
        elif edge == 1:
            draw.rectangle([0, size - t, size - 1, size - 1], fill=bleed)
        elif edge == 2:
            draw.rectangle([0, 0, t - 1, size - 1], fill=bleed)
        else:
            draw.rectangle([size - t, 0, size - 1, size - 1], fill=bleed)

    # Occasional tiny coordinate character in corner (a-h / 1-8 labels)
    if rng.random() < 0.22:
        draw = ImageDraw.Draw(bg)
        label = rng.choice("abcdefgh12345678")
        if rng.random() < 0.5:
            draw.text((3, 1), label, fill=opp_rgb + (225,))
        else:
            draw.text((size - 9, size - 12), label, fill=opp_rgb + (225,))

    return bg


def augment_tile(img: Image.Image, rng: random.Random) -> Image.Image:
    rgb = img.convert("RGB")
    # Simulates Instagram/TikTok/YouTube dark gradient scrims and night-mode dimming
    if rng.random() < 0.45:
        rgb = ImageEnhance.Brightness(rgb).enhance(rng.uniform(0.42, 1.08))
    if rng.random() < 0.35:
        rgb = ImageEnhance.Contrast(rgb).enhance(rng.uniform(0.75, 1.15))
    if rng.random() < 0.20:
        rgb = rgb.filter(ImageFilter.GaussianBlur(radius=rng.uniform(0.3, 0.75)))
    if rng.random() < 0.45:
        buf = io.BytesIO()
        rgb.save(buf, format="JPEG", quality=rng.randint(58, 94))
        buf.seek(0)
        rgb = Image.open(buf).convert("RGB")
    return rgb


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=Path("ml/dataset"))
    parser.add_argument("--svg-cache", type=Path, default=Path("ml/svgs"))
    parser.add_argument("--samples-per-class", type=int, default=800)
    parser.add_argument("--img-size", type=int, default=64)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    rng = random.Random(args.seed)
    lichess_sprites, neo_sprites = download_svgs(args.svg_cache)

    empty_dir = args.out / "00_empty"
    empty_dir.mkdir(parents=True, exist_ok=True)
    for i in range(args.samples_per_class):
        tile = make_square_bg(args.img_size, rng)
        if rng.random() < 0.18:
            draw = ImageDraw.Draw(tile)
            c = args.img_size // 2
            r = args.img_size // 7
            draw.ellipse([c - r, c - r, c + r, c + r], fill=(40, 40, 40, 60))
        augment_tile(tile, rng).save(empty_dir / f"empty_{i:04d}.png")

    for cls_name in PIECE_TO_CLASS.values():
        l_list = lichess_sprites[cls_name]
        n_list = neo_sprites[cls_name]
        if not l_list:
            raise RuntimeError(f"No SVG sprites rendered for {cls_name}")
        cls_dir = args.out / cls_name
        cls_dir.mkdir(parents=True, exist_ok=True)
        for i in range(args.samples_per_class):
            # 35% procedural Neo-style flat silhouettes, 65% clean Lichess Staunton/modern sets
            sprite = rng.choice(n_list) if rng.random() < 0.35 else rng.choice(l_list)
            bg = make_square_bg(args.img_size, rng)

            scale_w = rng.uniform(0.76, 1.00)
            scale_h = scale_w * rng.uniform(0.95, 1.05)
            tw = max(24, int(args.img_size * scale_w))
            th = max(24, int(args.img_size * scale_h))
            resized = sprite.resize((tw, th), Image.Resampling.LANCZOS)

            max_shift_x = max(2, (args.img_size - tw) // 2 + 4)
            max_shift_y = max(2, (args.img_size - th) // 2 + 4)
            ox = (args.img_size - tw) // 2 + rng.randint(-max_shift_x, max_shift_x)
            oy = (args.img_size - th) // 2 + rng.randint(-max_shift_y, max_shift_y)
            bg.alpha_composite(resized, dest=(ox, oy))

            augment_tile(bg, rng).save(cls_dir / f"{cls_name}_{i:04d}.png")

    print(
        f"Generated {args.samples_per_class * 13} tiles across 13 classes in {args.out}"
    )


if __name__ == "__main__":
    main()
