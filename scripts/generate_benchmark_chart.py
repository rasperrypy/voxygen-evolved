#!/usr/bin/env python3
"""Generates docs/benchmark-comparison.png from the recorded benchmark medians.

Current data: section 1 of docs/benchmark-results.md (Voxy World Gen V2 2.2.4
vs Voxygen Evolved 3.3.0 vs Voxygen Evolved 3.3.0 + C2ME 0.3.6.0.0).

Usage: python3 scripts/generate_benchmark_chart.py   (Windows: py -3 ...)
Requires Pillow (PIL).
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "benchmark-comparison.png"

W, H = 1800, 1440
BG = "#0B1220"
BORDER = "#24324C"
TEXT = "#F8FAFC"
MUTED = "#A8B6CC"
DIM = "#7C8BA3"
BASE = "#94A3B8"
BLUE = "#60A5FA"
GREEN = "#34D399"
AMBER = "#FBBF24"
ROW_A = "#0F1829"
ROW_B = "#0C1423"
HEADER = "#17243D"


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont:
    if bold:
        candidates = [
            "C:/Windows/Fonts/segoeuib.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
        ]
    else:
        candidates = [
            "C:/Windows/Fonts/segoeui.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
            "/System/Library/Fonts/Supplemental/Arial.ttf",
        ]
    for candidate in candidates:
        path = Path(candidate)
        if path.exists():
            return ImageFont.truetype(str(path), size)
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def text_width(draw: ImageDraw.ImageDraw, text: str, fnt: ImageFont.FreeTypeFont) -> int:
    box = draw.textbbox((0, 0), text, font=fnt)
    return box[2] - box[0]


def fit_font(draw: ImageDraw.ImageDraw, text: str, size: int, max_width: int, bold: bool = False):
    fnt = font(size, bold)
    while size > 11 and text_width(draw, text, fnt) > max_width:
        size -= 1
        fnt = font(size, bold)
    return fnt


def pill(draw: ImageDraw.ImageDraw, right: int, top: int, text: str, fill: str, outline: str, color: str, size: int = 18) -> int:
    fnt = font(size, True)
    w = text_width(draw, text, fnt) + 40
    h = 42
    draw.rounded_rectangle((right - w, top, right, top + h), radius=21, fill=fill, outline=outline, width=2)
    draw.text((right - w + 20, top + (h - fnt.size) // 2 - 2), text, font=fnt, fill=color)
    return w


def main() -> None:
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)

    # Header
    d.text((70, 38), "Voxy 2.2.4 vs Voxygen Evolved 3.3.0 (+ C2ME)", font=font(44, True), fill=TEXT)
    subtitle = "Minecraft 1.21.11 Fabric server  ·  unmodded bot  ·  35 s  ·  4 interleaved runs/config  ·  12 logical cores  ·  Dec 24, 2026"
    d.text((72, 98), subtitle, font=fit_font(d, subtitle, 19, 1180), fill=MUTED)
    pill(d, W - 70, 36, "C2ME 10 THREADS · 2.62× BASE", "#0E2B22", GREEN, GREEN)
    pill(d, W - 70, 86, "VANILLA PATH 1.21× BASE (+20.6%)", "#1A2233", BLUE, BLUE, 16)

    # Summary cards
    card_y, card_h, gap = 154, 178, 20
    card_w = (W - 140 - 3 * gap) // 4

    def card(idx: int, accent: str, label: str, value: str, sub1: str, sub2: str):
        x = 70 + idx * (card_w + gap)
        d.rounded_rectangle((x, card_y, x + card_w, card_y + card_h), radius=18, fill="#101C31", outline=accent, width=2)
        d.rounded_rectangle((x + 22, card_y + 20, x + 29, card_y + 44), radius=3, fill=accent)
        d.text((x + 40, card_y + 18), label, font=fit_font(d, label, 16, card_w - 58, True), fill=accent)
        vf = font(54, True)
        d.text((x + 24, card_y + 48), value, font=vf, fill=TEXT)
        vw = text_width(d, value, vf)
        d.text((x + 34 + vw, card_y + 76), "chunks/s", font=font(19, True), fill=MUTED)
        d.text((x + 26, card_y + 118), sub1, font=fit_font(d, sub1, 15, card_w - 46), fill=MUTED)
        d.text((x + 26, card_y + 142), sub2, font=fit_font(d, sub2, 14, card_w - 46, True), fill=TEXT)

    card(0, BASE, "VOXY 2.2.4 · BASE", "39.53",
         "Range 39.07–41.01 · 4 runs", "Median 1,386.5 chunks / 35 s")
    card(1, BLUE, "VOXYGEN EVOLVED 3.3.0", "47.66",
         "Range 47.42–52.03 · limit 64", "1.21× base (+20.6%) · 4 runs")
    card(2, GREEN, "VOXYGEN + C2ME · DEFAULT", "62.45",
         "4 threads under -Xmx3G · limit 64", "1.58× base (+58.0%) · 1.31× Voxygen")
    card(3, AMBER, "VOXYGEN + C2ME · 10 THREADS", "103.46",
         "Limit 120 · range 85.22–116.78", "2.62× base (+161.7%) · 2.17× Voxygen")

    # Caveat strip
    note_y = 348
    d.rounded_rectangle((70, note_y, W - 70, note_y + 60), radius=14, fill="#221B0D", outline="#5C4816", width=1)
    d.text((92, note_y + 8),
           "Shared host: desktop apps used CPU during the session. Configurations were interleaved in 4 rotating rounds; medians are shown and whiskers show min–max.",
           font=fit_font(d, "Shared host: desktop apps used CPU during the session. Configurations were interleaved in 4 rotating rounds; medians are shown and whiskers show min–max.", 19, 1620, True), fill="#FDE68A")
    d.text((92, note_y + 34),
           "Official Voxy World Gen V2 2.2.4 base vs Voxygen Evolved 3.3.0. No Voxy or Tellus jar on the server; Voxy rendering, ingestion and client FPS are not measured.",
           font=fit_font(d, "Official Voxy World Gen V2 2.2.4 base vs Voxygen Evolved 3.3.0. No Voxy or Tellus jar on the server; Voxy rendering, ingestion and client FPS are not measured.", 15, 1620), fill="#D6B866")

    # Bar chart (medians with min-max whiskers)
    d.text((70, 430), "Median throughput — chunks/s (higher is better; whiskers = min–max of 4 runs)",
           font=font(23, True), fill=TEXT)
    x0, x1 = 330, 1640
    vmax = 130.0
    top = 492
    bar_h, row_gap = 42, 20
    axis_bottom = top + 4 * (bar_h + row_gap) + 6
    grid_font = font(15)
    for tick in range(0, 131, 10):
        tx = x0 + int((x1 - x0) * tick / vmax)
        d.line((tx, top - 8, tx, axis_bottom), fill="#1B2740", width=1)
        tw = text_width(d, str(tick), grid_font)
        d.text((tx - tw // 2, axis_bottom + 6), str(tick), font=grid_font, fill=DIM)

    bars = [
        ("Voxy World Gen V2 2.2.4", "base · limit 20", 39.53, 39.07, 41.01, BASE),
        ("Voxygen Evolved 3.3.0", "no C2ME · limit 64", 47.66, 47.42, 52.03, BLUE),
        ("Voxygen + C2ME", "default · 4 threads · limit 64", 62.45, 57.80, 69.34, GREEN),
        ("Voxygen + C2ME", "10 threads · limit 120", 103.46, 85.22, 116.78, AMBER),
    ]
    for i, (name, sub, med, lo, hi, color) in enumerate(bars):
        y = top + i * (bar_h + row_gap)
        cy = y + bar_h // 2
        d.text((82, y + 1), name, font=fit_font(d, name, 19, 228, True), fill=TEXT)
        d.text((82, y + 23), sub, font=fit_font(d, sub, 14, 228), fill=MUTED)
        bx0 = x0 + int((x1 - x0) * med / vmax)
        d.rounded_rectangle((x0, y, bx0, y + bar_h), radius=8, fill=color)
        wlo = x0 + int((x1 - x0) * lo / vmax)
        whi = x0 + int((x1 - x0) * hi / vmax)
        d.line((wlo, cy, whi, cy), fill=TEXT, width=2)
        d.line((wlo, cy - 9, wlo, cy + 9), fill=TEXT, width=2)
        d.line((whi, cy - 9, whi, cy + 9), fill=TEXT, width=2)
        vf = font(22, True)
        vtext = f"{med:.2f}"
        lx = whi + 14
        d.text((lx, y + 4), vtext, font=vf, fill=color)
        d.text((lx + text_width(d, vtext, vf) + 8, y + 13), f"({lo:.2f}–{hi:.2f})", font=font(14), fill=MUTED)

    # Comparison table
    tx, ty = 70, 922
    col_w = [330, 420, 420, 490]
    header_h = 46
    row_h = 44
    d.rounded_rectangle((tx, ty, tx + sum(col_w), ty + header_h), radius=12, fill=HEADER)
    headers = ["Criterion", "Voxy World Gen V2 2.2.4 (base)", "Voxygen Evolved 3.3.0", "Voxygen Evolved 3.3.0 + C2ME 0.3.6.0.0"]
    colors = [TEXT, BASE, BLUE, GREEN]
    cx = tx
    for i, (head, width) in enumerate(zip(headers, col_w)):
        d.text((cx + 20, ty + 12), head, font=fit_font(d, head, 20, width - 36, True), fill=colors[i])
        cx += width

    rows = [
        ("Mod jar", "Voxy World Gen V2 2.2.4 (official release)", "voxygen-evolved-1.21.11-3.3.0.jar", "Voxygen 3.3.0 + c2me-fabric 0.3.6.0.0"),
        ("Effective in-flight limit", "20 (default)", "64 (new default)", "64 default (4 threads)  ·  120 with 10 threads"),
        ("Median throughput (4 runs)", "39.53 chunks/s  (39.07–41.01)", "47.66 chunks/s  (47.42–52.03)", "62.45 default  ·  103.46 with 10 threads"),
        ("versus Voxy 2.2.4 base", "—", "1.21× (+20.6%)", "1.58× default  ·  2.62× with 10 threads"),
        ("Median chunks per 35 s run", "1,386.5", "1,669.5", "2,187.5 default  ·  3,622 with 10 threads"),
        ("World generation", "Minecraft vanilla generator + server tickets", "Same vanilla generator + tickets", "Same + C2ME parallel vanilla generation"),
    ]
    y = ty + header_h
    for idx, row in enumerate(rows):
        fill = ROW_A if idx % 2 == 0 else ROW_B
        is_key = idx == 2
        d.rectangle((tx, y, tx + sum(col_w), y + row_h), fill=fill)
        if is_key:
            d.rectangle((tx, y, tx + 5, y + row_h), fill=GREEN)
        cx = tx
        for i, (val, width) in enumerate(zip(row, col_w)):
            color = TEXT if i == 0 else colors[i]
            bold = is_key or i == 0
            fnt = fit_font(d, val, 17 if i == 0 else 16, width - 40, bold)
            d.text((cx + 20, y + (row_h - fnt.size) // 2 - 2), val, font=fnt, fill=color)
            cx += width
        y += row_h

    for line_y in range(ty + header_h, y, row_h):
        d.line((tx, line_y, tx + sum(col_w), line_y), fill="#1B2740", width=1)
    cx = tx + col_w[0]
    for width in col_w[:-1]:
        d.line((cx, ty + 8, cx, y - 8), fill="#24324C", width=1)
        cx += width
    d.rounded_rectangle((tx, ty, tx + sum(col_w), y), radius=12, outline=BORDER, width=1)

    # Footer
    fy = y + 20
    d.rounded_rectangle((70, fy, W - 70, H - 22), radius=16, fill="#0E1728", outline="#1E2C44", width=1)
    d.text((92, fy + 10), "PROTOCOL, NOTES & LIMITS", font=font(17, True), fill=MUTED)
    lines = [
        ("Protocol: Fabric 1.21.11 server (Loader 0.18.3, Fabric API 0.141.1, Java 21, -Xms1G -Xmx3G) + unmodded Mineflayer 4.39.1 bot; 35 s after spawn, then /stop. 16 runs interleaved in 4 rounds.", True),
        ("Fresh copy of one pre-generated template world (seed 424242, view/sim distance 4) per run. Throughput = chunks persisted in voxy_gen_*.bin ÷ measured window. 0 warnings, 0 errors.", True),
        ("Shared host: background desktop apps used CPU, so absolute rates varied. C2ME 10 threads was above 2× base in every round (2.16–2.87×); 3× was not reached.", False),
        ("C2ME default parallelism is heap-limited to 4 threads at -Xmx3G; the 10-thread series sets globalExecutorParallelism = 10 in config/c2me.toml. Auto-tune limit = max(maxActiveTasks, min(128, threads × 12)).", False),
        ("No Voxy, Tellus or GUI client was used. Earlier 3.2.0 benchmark (base 37.02, Voxygen 3.2.0 38.63) and full data: docs/benchmark-results.md", False),
    ]
    ly = fy + 38
    for line, important in lines:
        d.text((92, ly), line, font=fit_font(d, line, 15 if important else 14, W - 190), fill=TEXT if important else MUTED)
        ly += 24

    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT)
    print(f"wrote {OUT} ({W}x{H})")


if __name__ == "__main__":
    main()
