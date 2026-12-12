"""
Generates a color-invariant, multi-style 64x64 chess square training dataset:
- 23 open-source Lichess Staunton/modern SVG piece sets
- 3 procedural Chess.com-style SVG sets (Neo flat, Classic bold-outlined, Wood/Glass tinted)
- Curated Chess.com/Lichess themes + randomized full-spectrum HSV/RGB square colors
  (including Gray/Orange, Purple/Cream, Red/Tan, Teal/Slate, Charcoal/Gray)
- 2.5x oversampling of `00_empty` tiles (with coords, dots, noise, bleeds) to prevent
  hallucinated "fake pawns" on unseen board colors.
"""

import argparse
import colorsys
import io
import random
import re
import urllib.request
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter
import resvg_py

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
    "caliente",
    "dubrovny",
    "firi",
    "governor",
    "leipzig",
    "monarchy",
    "mpchess",
    "reillycraig",
    "riohacha",
    "tatiana",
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

CURATED_BOARD_THEMES = [
    ((238, 238, 210), (118, 150, 86)),   # Chess.com Green
    ((240, 217, 181), (181, 136, 99)),   # Lichess Brown
    ((180, 180, 180), (226, 132, 54)),   # Gray / Orange
    ((228, 228, 228), (212, 118, 45)),   # Light Gray / Orange
    ((135, 135, 138), (225, 125, 48)),   # Mid Gray / Bright Orange
    ((236, 236, 236), (110, 140, 170)),  # Sky / Blue
    ((235, 220, 200), (168, 118, 86)),   # Wood / Walnut
    ((232, 226, 238), (138, 108, 168)),  # Purple / Cream
    ((238, 225, 220), (185, 82, 74)),    # Red / Tan
    ((228, 238, 242), (117, 155, 178)),  # Icy Sea
    ((210, 210, 210), (125, 125, 125)),  # Neutral Gray
    ((165, 165, 165), (90, 90, 90)),     # Dark Gray
    ((245, 245, 245), (120, 120, 120)),  # Monochrome / Newspaper
    ((205, 205, 205), (72, 135, 145)),   # Teal / Gray
]

HIGHLIGHT_TINTS = [
    (246, 246, 105, 125),
    (186, 202, 68, 120),
    (205, 210, 106, 110),
    (100, 180, 230, 95),
    (220, 75, 75, 110),
]


def _piece_paths(piece_type: str) -> tuple[str, str]:
    if piece_type == "P":
        body = (
            '<circle cx="50" cy="29" r="12.5"/>'
            '<rect x="37" y="42" width="26" height="5" rx="2.5"/>'
            '<path d="M41 47 C41 60, 33 72, 29 79 L71 79 C67 72, 59 60, 59 47 Z"/>'
            '<rect x="24" y="79" width="52" height="8.5" rx="3"/>'
        )
        inner = '<path d="M36 74 L64 74" stroke="{accent}" stroke-width="2" opacity="0.65"/>'
    elif piece_type == "R":
        body = (
            '<path d="M27 19 L36 19 L36 27 L44 27 L44 19 L56 19 L56 27 L64 27 L64 19 L73 19 '
            'L73 35 L65 41 L65 73 L74 79 L74 87.5 L26 87.5 L26 79 L35 73 L35 41 L27 35 Z"/>'
        )
        inner = (
            '<rect x="34" y="38" width="32" height="3" fill="{accent}" opacity="0.7"/>'
            '<rect x="33" y="72" width="34" height="3" fill="{accent}" opacity="0.7"/>'
        )
    elif piece_type == "N":
        body = (
            '<path d="M26 87.5 L26 79 L35 73 '
            'C36 62, 43 52, 49 46 C43 47, 36 51, 31 54 C27 55, 23 52, 23 47 '
            'C24 41, 32 32, 39 27 L39 17 L47 22 L54 15 L56 23 '
            'C69 27, 76 42, 74 63 L70 73 L76 79 L76 87.5 Z"/>'
        )
        inner = (
            '<circle cx="40" cy="36" r="2.2" fill="{accent}"/>'
            '<path d="M35 73 L68 73" stroke="{accent}" stroke-width="2.5"/>'
        )
    elif piece_type == "B":
        body = (
            '<circle cx="50" cy="17" r="5"/>'
            '<path d="M50 22 C36 33, 33 50, 39 65 L35 73 L26 79 L26 87.5 L74 87.5 '
            'L74 79 L65 73 L61 65 C67 50, 64 33, 50 22 Z"/>'
        )
        inner = (
            '<path d="M44 43 L56 55 M56 43 L44 55" stroke="{accent}" stroke-width="3" stroke-linecap="round"/>'
            '<rect x="35" y="69" width="30" height="3" fill="{accent}" opacity="0.8"/>'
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
            '<rect x="30" y="68" width="40" height="3" fill="{accent}" opacity="0.8"/>'
            '<rect x="28" y="76" width="44" height="2.8" fill="{accent}" opacity="0.8"/>'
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
            '<path d="M50 34 L50 64" stroke="{accent}" stroke-width="2.5" opacity="0.7"/>'
            '<rect x="31" y="69" width="38" height="3" fill="{accent}" opacity="0.8"/>'
            '<rect x="28" y="76.5" width="44" height="2.8" fill="{accent}" opacity="0.8"/>'
        )
    return body, inner


def build_styled_svg(
    piece_type: str,
    fill: str,
    shade: str,
    accent: str,
    stroke: str = "none",
    stroke_width: float = 0.0,
) -> str:
    body, inner_tmpl = _piece_paths(piece_type)
    inner = inner_tmpl.format(accent=accent)
    clip_right = '<clipPath id="r"><rect x="50" y="0" width="50" height="100"/></clipPath>'
    stroke_attr = f' stroke="{stroke}" stroke-width="{stroke_width}" stroke-linejoin="round"' if stroke != "none" else ""
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">'
        f'<defs>{clip_right}</defs>'
        f'<g fill="{fill}"{stroke_attr}>{body}</g>'
        f'<g fill="{shade}" clip-path="url(#r)" opacity="0.45">{body}</g>'
        f'{inner}'
        f'</svg>'
    )


def render_synthetic_chesscom_variants() -> dict[str, list[Image.Image]]:
    """
    Renders three distinct Chess.com-style synthetic piece families:
    1) Neo (flat unoutlined modern)
    2) Classic / Cases (crisp dark-outlined Staunton)
    3) Wood / Glass / Bases (warm wood, ivory, slate-blue, tinted styles)
    """
    variants: dict[str, list[Image.Image]] = {cls: [] for cls in PIECE_TO_CLASS.values()}

    white_specs = [
        # Neo-like unoutlined
        ("#F8F8F8", "#CECECE", "#B0B0B0", "none", 0.0),
        ("#FFFDF5", "#DCD6C8", "#A8A296", "none", 0.0),
        ("#EFEFEF", "#C4C4C4", "#989898", "none", 0.0),
        # Classic / Cases outlined
        ("#FFFFFF", "#DCDCDC", "#2B2B2B", "#1E1E1E", 2.8),
        ("#F6E9D2", "#D8C29F", "#3B2818", "#22160D", 2.4),
        # Wood / Glass / Cool tinted
        ("#EED7B2", "#C7A678", "#7A5230", "#4A311B", 1.8),
        ("#DDEAF2", "#A9C8DC", "#4B6F86", "#2A475A", 1.8),
    ]
    black_specs = [
        # Neo-like charcoal
        ("#565352", "#353332", "#C8C6C4", "none", 0.0),
        ("#3B3A39", "#222120", "#B8B6B4", "none", 0.0),
        ("#4A4D52", "#2D3035", "#D0D2D6", "none", 0.0),
        # Classic / Cases bold black with white inner cuts
        ("#222222", "#101010", "#EAEAEA", "#111111", 1.8),
        ("#1E1E20", "#0E0E10", "#DCDCDC", "#F2F2F2", 1.4),
        # Wood / Dark walnut / Blue-glass dark pieces
        ("#6B4226", "#462814", "#DFC3A0", "#2A1509", 1.8),
        ("#325368", "#1E3545", "#C4DCEB", "#142632", 1.8),
    ]

    for code, cls_name in PIECE_TO_CLASS.items():
        is_white = code.startswith("w")
        ptype = code[1]
        specs = white_specs if is_white else black_specs
        for fill, shade, accent, stroke, sw in specs:
            svg_text = build_styled_svg(ptype, fill, shade, accent, stroke, sw)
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

    synth_rendered = render_synthetic_chesscom_variants()
    return lichess_rendered, synth_rendered


def random_hsv_rgb(rng: random.Random, s_range=(0.0, 0.85), v_range=(0.28, 0.96)) -> tuple[int, int, int]:
    h = rng.random()
    s = rng.uniform(*s_range)
    v = rng.uniform(*v_range)
    r, g, b = colorsys.hsv_to_rgb(h, s, v)
    return int(r * 255), int(g * 255), int(b * 255)


def pick_board_colors(rng: random.Random) -> tuple[tuple[int, int, int], tuple[int, int, int]]:
    # 60% completely randomized full-spectrum color pairs (makes CNN board-color invariant)
    if rng.random() < 0.60:
        c1 = random_hsv_rgb(rng, s_range=(0.0, 0.75), v_range=(0.55, 0.96))
        c2 = random_hsv_rgb(rng, s_range=(0.0, 0.85), v_range=(0.25, 0.88))
        return (c1, c2) if rng.random() < 0.5 else (c2, c1)
    return rng.choice(CURATED_BOARD_THEMES)


def make_square_bg(size: int, rng: random.Random) -> Image.Image:
    light, dark = pick_board_colors(rng)
    is_light = rng.random() < 0.5
    base_rgb = light if is_light else dark
    opp_rgb = dark if is_light else light
    jitter = tuple(max(0, min(255, c + rng.randint(-10, 10))) for c in base_rgb)

    # 20% chance of subtle wood/marble texture noise on the square background
    if rng.random() < 0.20:
        arr = np.full((size, size, 4), jitter + (255,), dtype=np.int16)
        noise = np.random.randint(-9, 10, size=(size, size, 1), dtype=np.int16)
        arr[:, :, :3] = np.clip(arr[:, :, :3] + noise, 0, 255)
        bg = Image.fromarray(arr.astype(np.uint8), mode="RGBA")
    else:
        bg = Image.new("RGBA", (size, size), jitter + (255,))

    if rng.random() < 0.22:
        overlay = Image.new("RGBA", (size, size), rng.choice(HIGHLIGHT_TINTS))
        bg = Image.alpha_composite(bg, overlay)

    # Slight 1-2px neighbor square bleed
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


def apply_ui_overlay(tile: Image.Image, rng: random.Random) -> Image.Image:
    """
    Composites semi-transparent UI chrome (Reddit < / > carousel arrows, Instagram/YouTube
    play/pause icons, corner badges, and outlined social buttons) so the CNN learns to
    ignore translucent buttons on empty tiles and read pieces underneath them.
    """
    overlay = Image.new("RGBA", tile.size, (0, 0, 0, 0))
    draw = ImageDraw.Draw(overlay)
    s = tile.size[0]
    kind = rng.choice(["chevron", "chevron", "play", "badge", "icon_outline"])

    if kind == "chevron":
        is_dark = rng.random() < 0.70
        bg_alpha = rng.randint(85, 175)
        bg_col = (24, 24, 24, bg_alpha) if is_dark else (240, 240, 240, bg_alpha)
        fg_col = (248, 248, 248, rng.randint(155, 240)) if is_dark else (30, 30, 30, rng.randint(155, 240))

        rad = int(s * rng.uniform(0.24, 0.42))
        edge_pos = rng.choice(["left", "right", "center"])
        if edge_pos == "left":
            cx = int(s * rng.uniform(0.22, 0.38))
        elif edge_pos == "right":
            cx = int(s * rng.uniform(0.62, 0.78))
        else:
            cx = int(s * rng.uniform(0.38, 0.62))
        cy = int(s * rng.uniform(0.32, 0.68))

        draw.ellipse([cx - rad, cy - rad, cx + rad, cy + rad], fill=bg_col)
        arm = max(4, int(rad * 0.48))
        stroke_w = max(2, s // 24)
        if edge_pos == "left" or (edge_pos == "center" and rng.random() < 0.5):
            # '<' chevron
            pts = [(cx + arm // 2, cy - arm), (cx - arm // 2, cy), (cx + arm // 2, cy + arm)]
        else:
            # '>' chevron
            pts = [(cx - arm // 2, cy - arm), (cx + arm // 2, cy), (cx - arm // 2, cy + arm)]
        draw.line(pts, fill=fg_col, width=stroke_w, joint="curve")

    elif kind == "play":
        bg_alpha = rng.randint(75, 165)
        rad = int(s * rng.uniform(0.26, 0.42))
        cx = int(s * rng.uniform(0.35, 0.65))
        cy = int(s * rng.uniform(0.35, 0.65))
        draw.ellipse([cx - rad, cy - rad, cx + rad, cy + rad], fill=(20, 20, 20, bg_alpha))
        tri_r = max(5, int(rad * 0.55))
        fg = (250, 250, 250, rng.randint(150, 235))
        draw.polygon(
            [(cx - tri_r // 2, cy - tri_r), (cx - tri_r // 2, cy + tri_r), (cx + tri_r, cy)],
            fill=fg,
        )

    elif kind == "badge":
        # Corner pill like "1/4" or counter tag
        pw = int(s * rng.uniform(0.35, 0.58))
        ph = int(s * rng.uniform(0.20, 0.30))
        x0 = rng.choice([2, s - pw - 2])
        y0 = rng.choice([2, s - ph - 2])
        draw.rounded_rectangle(
            [x0, y0, x0 + pw, y0 + ph],
            radius=ph // 2,
            fill=(18, 18, 18, rng.randint(110, 195)),
        )
        draw.line(
            [(x0 + 5, y0 + ph // 2), (x0 + pw - 5, y0 + ph // 2)],
            fill=(245, 245, 245, rng.randint(140, 220)),
            width=max(2, ph // 4),
        )

    else:
        # Outlined social icon (comment bubble / heart / circle)
        rad = int(s * rng.uniform(0.18, 0.34))
        cx = int(s * rng.uniform(0.28, 0.72))
        cy = int(s * rng.uniform(0.28, 0.72))
        col = (248, 248, 248, rng.randint(115, 215))
        draw.ellipse([cx - rad, cy - rad, cx + rad, cy + rad], outline=col, width=max(2, s // 22))

    return Image.alpha_composite(tile, overlay)


def augment_tile(img: Image.Image, rng: random.Random) -> Image.Image:
    rgb = img.convert("RGB")
    if rng.random() < 0.40:
        rgb = ImageEnhance.Brightness(rgb).enhance(rng.uniform(0.45, 1.08))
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
    parser.add_argument("--samples-per-class", type=int, default=950)
    parser.add_argument("--empty-multiplier", type=float, default=2.5)
    parser.add_argument("--img-size", type=int, default=64)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    rng = random.Random(args.seed)
    np.random.seed(args.seed)
    lichess_sprites, synth_sprites = download_svgs(args.svg_cache)

    empty_count = int(args.samples_per_class * args.empty_multiplier)
    empty_dir = args.out / "00_empty"
    empty_dir.mkdir(parents=True, exist_ok=True)
    for i in range(empty_count):
        tile = make_square_bg(args.img_size, rng)
        if rng.random() < 0.22:
            draw = ImageDraw.Draw(tile)
            c = args.img_size // 2
            r = rng.randint(args.img_size // 9, args.img_size // 6)
            dot_tone = rng.randint(25, 90) if rng.random() < 0.7 else rng.randint(170, 230)
            draw.ellipse([c - r, c - r, c + r, c + r], fill=(dot_tone, dot_tone, dot_tone, 70))
        if rng.random() < 0.32:
            tile = apply_ui_overlay(tile, rng)
        augment_tile(tile, rng).save(empty_dir / f"empty_{i:04d}.png")

    for cls_name in PIECE_TO_CLASS.values():
        l_list = lichess_sprites[cls_name]
        s_list = synth_sprites[cls_name]
        if not l_list:
            raise RuntimeError(f"No SVG sprites rendered for {cls_name}")
        cls_dir = args.out / cls_name
        cls_dir.mkdir(parents=True, exist_ok=True)
        for i in range(args.samples_per_class):
            # 35% procedural Chess.com styles (Neo/Classic/Wood), 65% Lichess sets
            sprite = rng.choice(s_list) if rng.random() < 0.35 else rng.choice(l_list)
            bg = make_square_bg(args.img_size, rng)

            scale_w = rng.uniform(0.74, 1.00)
            scale_h = scale_w * rng.uniform(0.95, 1.05)
            tw = max(24, int(args.img_size * scale_w))
            th = max(24, int(args.img_size * scale_h))
            resized = sprite.resize((tw, th), Image.Resampling.LANCZOS)

            max_shift_x = max(2, (args.img_size - tw) // 2 + 4)
            max_shift_y = max(2, (args.img_size - th) // 2 + 4)
            ox = (args.img_size - tw) // 2 + rng.randint(-max_shift_x, max_shift_x)
            oy = (args.img_size - th) // 2 + rng.randint(-max_shift_y, max_shift_y)
            bg.alpha_composite(resized, dest=(ox, oy))
            if rng.random() < 0.28:
                bg = apply_ui_overlay(bg, rng)

            augment_tile(bg, rng).save(cls_dir / f"{cls_name}_{i:04d}.png")

    total = empty_count + args.samples_per_class * 12
    print(f"Generated {total} tiles ({empty_count} empty, {args.samples_per_class}/piece) in {args.out}")


if __name__ == "__main__":
    main()
