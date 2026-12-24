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

W, H = 1600, 980
BG = "#0B1220"
BORDER = "#24324C"
TEXT = "#F8FAFC"
MUTED = "#A8B6CC"
DIM = "#7C8BA3"
BASE = "#94A3B8"
BLUE = "#60A5FA"
GREEN = "#34D399"
AMBER = "#FBBF24"

PC_SPECS_1 = "AMD Ryzen 5 5500 (6 cores / 12 threads)  ·  32 GB DDR4-3200  ·  AMD Radeon RX 5600 XT  ·  Windows 10 Pro (10.0.19045)"
PC_SPECS_2 = "Temurin JDK 21.0.12.1  ·  Minecraft 1.21.11  ·  Fabric Loader 0.18.3  ·  Fabric API 0.141.1  ·  server -Xms1G -Xmx3G"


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


def main() -> None:
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)
    margin = 64
    content_w = W - 2 * margin

    # Header
    d.text((margin, 32), "Voxy 2.2.4 vs Voxygen Evolved 3.3.0 (+ C2ME)", font=font(44, True), fill=TEXT)
    subtitle = "Median throughput in chunks/s  ·  Minecraft 1.21.11 Fabric server  ·  unmodded bot  ·  35 s × 4 runs per config  ·  Dec 24, 2026"
    d.text((margin + 2, 90), subtitle, font=fit_font(d, subtitle, 19, content_w), fill=MUTED)

    # Test PC specs panel
    py, ph = 136, 112
    d.rounded_rectangle((margin, py, margin + content_w, py + ph), radius=16, fill="#101C31", outline=BORDER, width=2)
    d.text((margin + 24, py + 14), "TEST PC — REFERENCE", font=font(15, True), fill=BLUE)
    d.text((margin + 24, py + 40), PC_SPECS_1, font=fit_font(d, PC_SPECS_1, 21, content_w - 48, True), fill=TEXT)
    d.text((margin + 24, py + 74), PC_SPECS_2, font=fit_font(d, PC_SPECS_2, 17, content_w - 48), fill=MUTED)

    # Bar chart
    d.text((margin, 282), "Median throughput — chunks/s", font=font(25, True), fill=TEXT)
    legend = "4 runs per configuration · interleaved in 4 rotating rounds · medians shown"
    lf = fit_font(d, legend, 15, 560)
    d.text((W - margin - text_width(d, legend, lf), 292), legend, font=lf, fill=DIM)

    label_w = 300
    x0, x1 = margin + label_w + 16, 1360
    vmax = 130.0
    top = 344
    bar_h, row_gap = 54, 26
    chart_bottom = top + 4 * bar_h + 3 * row_gap
    axis_bottom = chart_bottom + 8
    grid_font = font(14)
    for tick in range(0, 121, 20):
        tx = x0 + int((x1 - x0) * tick / vmax)
        d.line((tx, top - 8, tx, axis_bottom), fill="#1B2740", width=1)
        tw = text_width(d, str(tick), grid_font)
        d.text((tx - tw // 2, axis_bottom + 8), str(tick), font=grid_font, fill=DIM)

    bars = [
        ("Voxy World Gen V2 2.2.4", "base · limit 20", 39.53, 39.07, 41.01, BASE, "baseline"),
        ("Voxygen Evolved 3.3.0", "no C2ME · limit 64", 47.66, 47.42, 52.03, BLUE, "1.21× base"),
        ("Voxygen + C2ME", "default · 4 threads · limit 64", 62.45, 57.80, 69.34, GREEN, "1.58× base"),
        ("Voxygen + C2ME", "10 threads · limit 120", 103.46, 85.22, 116.78, AMBER, "2.62× base"),
    ]
    vf = font(27, True)
    for i, (name, sub, med, lo, hi, color, ratio) in enumerate(bars):
        y = top + i * (bar_h + row_gap)
        d.text((margin, y + 4), name, font=fit_font(d, name, 20, label_w, True), fill=TEXT)
        d.text((margin, y + 30), sub, font=fit_font(d, sub, 14, label_w), fill=MUTED)
        bx = x0 + int((x1 - x0) * med / vmax)
        d.rounded_rectangle((x0, y + 2, bx, y + bar_h - 2), radius=10, fill=color)
        lx = bx + 16
        d.text((lx, y + 1), f"{med:.2f}", font=vf, fill=color)
        d.text((lx, y + 34), f"{ratio} · range {lo:.2f}–{hi:.2f}", font=font(14), fill=MUTED)

    # Notes panel
    fy = 712
    d.rounded_rectangle((margin, fy, margin + content_w, H - 30), radius=16, fill="#0E1728", outline="#1E2C44", width=1)
    d.text((margin + 24, fy + 16), "NOTES & LIMITS", font=font(15, True), fill=MUTED)
    notes = [
        "Protocol: fresh copy of a seed-424242 template world per run (view/sim distance 4); 35 s after bot spawn; throughput = chunks persisted in voxy_gen_*.bin. 16 runs, 0 warnings, 0 errors.",
        "Shared desktop host: background apps used CPU during the session, so absolute rates vary. No Voxy or Tellus jar was installed; ingestion, rendering and client FPS are not measured.",
        "C2ME 0.3.6.0.0 is optional and external. Default C2ME uses 4 threads under -Xmx3G; the 10-thread series sets globalExecutorParallelism = 10. Auto-tune: max(maxActiveTasks, min(128, threads × 12)).",
        "Full protocol, raw runs and tuning checks: docs/benchmark-results.md",
    ]
    ny = fy + 48
    for i, note in enumerate(notes):
        d.text((margin + 24, ny), note, font=fit_font(d, note, 15, content_w - 48), fill=TEXT if i == 0 else MUTED)
        ny += 36

    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT)
    print(f"wrote {OUT} ({W}x{H})")


if __name__ == "__main__":
    main()
