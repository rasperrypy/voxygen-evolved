#!/usr/bin/env python3
"""Generates docs/benchmark-comparison.png from the recorded benchmark medians.

Usage: python3 scripts/generate_benchmark_chart.py   (Windows: py -3 ...)
Requires Pillow (PIL). Protocol and raw runs: docs/benchmark-results.md.
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "benchmark-comparison.png"

W, H = 1800, 1500
BG = "#0B1220"
CARD_BLUE = "#10203A"
CARD_GREEN = "#0F2625"
BORDER = "#24324C"
TEXT = "#F8FAFC"
MUTED = "#A8B6CC"
DIM = "#7C8BA3"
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
    while size > 13 and text_width(draw, text, fnt) > max_width:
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
    d.text((70, 40), "Voxygen Evolved 3.1.0 — Vanilla Path Benchmark", font=font(48, True), fill=TEXT)
    d.text((72, 104), "Before vs after  ·  real Minecraft 1.21.11 Fabric server  ·  headless bot  ·  12 logical cores  ·  December 24, 2026",
           font=font(22), fill=MUTED)

    pill(d, W - 70, 42, "+45.8% MEDIAN THROUGHPUT", "#0E2B22", GREEN, GREEN)
    pill(d, W - 70, 94, "VANILLA GENERATOR KEPT", "#2A2110", AMBER, AMBER)

    # Summary cards
    card_y, card_h, gap = 158, 186, 24
    card_w = (W - 140 - gap) // 2

    def card(x: int, fill: str, accent: str, label: str, value: str, unit: str, sub: str, sub2: str):
        d.rounded_rectangle((x, card_y, x + card_w, card_y + card_h), radius=20, fill=fill, outline=accent, width=2)
        d.rounded_rectangle((x + 28, card_y + 26, x + 36, card_y + 54), radius=4, fill=accent)
        d.text((x + 50, card_y + 24), label, font=font(20, True), fill=accent)
        vf = font(64, True)
        d.text((x + 30, card_y + 58), value, font=vf, fill=TEXT)
        vw = text_width(d, value, vf)
        d.text((x + 42 + vw, card_y + 88), unit, font=font(25, True), fill=MUTED)
        d.text((x + 32, card_y + 134), sub, font=font(20), fill=MUTED)
        d.text((x + 32, card_y + 158), sub2, font=font(17), fill=DIM)

    card(70, CARD_BLUE, BLUE, "VOXYGEN EVOLVED 3.0.0  ·  BEFORE  ·  MC 1.21.11",
         "29.79", "chunks/s",
         "Median of 3 runs  ·  35 s each  ·  20 active tasks",
         "Range 29.05–31.77  ·  median 1,043 chunks per run")
    card(70 + card_w + gap, CARD_GREEN, GREEN, "VOXYGEN EVOLVED 3.1.0  ·  AFTER  ·  MC 1.21.11",
         "43.43", "chunks/s",
         "Median of 3 runs  ·  35 s each  ·  20 active tasks",
         "Range 41.60–43.88  ·  median 1,520 chunks per run")

    # Caveat strip
    note_y = 360
    d.rounded_rectangle((70, note_y, W - 70, note_y + 58), radius=14, fill="#221B0D", outline="#5C4816", width=1)
    d.text((94, note_y + 9),
           "Vanilla worldgen only: no Tellus fast path, no Rust worldgen and no Voxy installed on this test server.",
           font=font(20, True), fill="#FDE68A")
    d.text((94, note_y + 34),
           "Same seed, same pre-generated template world, one unmodded headless bot. 3.1.0 keeps Minecraft's vanilla generator and ticket system; the gains come from less orchestration and network overhead.",
           font=font(15), fill="#D6B866")

    # Table
    tx, ty = 70, 442
    col_w = [350, 655, 655]
    header_h = 54
    row_h = 50
    d.rounded_rectangle((tx, ty, tx + sum(col_w), ty + header_h), radius=12, fill=HEADER)
    headers = ["Criterion", "Voxygen Evolved 3.0.0  (before)", "Voxygen Evolved 3.1.0  (after)"]
    cx = tx
    for i, (head, width) in enumerate(zip(headers, col_w)):
        d.text((cx + 24, ty + 15), head, font=font(22, True), fill=BLUE if i == 1 else GREEN if i == 2 else TEXT)
        cx += width

    rows = [
        ("Test jar",
         "voxygen-evolved-1.21.11-3.0.0.jar",
         "voxygen-evolved-1.21.11-3.1.0.jar"),
        ("Server / Java",
         "Minecraft 1.21.11 · Fabric Loader 0.18.3 · Fabric API 0.141.1 · Java 21",
         "Same server, new mod jar only"),
        ("Workload",
         "Seed 424242 · radius 128 · 35 s after bot spawn",
         "Seed 424242 · radius 128 · 35 s after bot spawn"),
        ("Active chunk limit",
         "20 (default)",
         "20 (default; 48 tested → 40.68 median, not adopted)"),
        ("Generation throughput · median",
         "29.79 chunks/s  (29.05 – 31.77)",
         "43.43 chunks/s  (41.60 – 43.88)  ·  1.46× (+45.8%)"),
        ("Chunks generated · median",
         "1,043 per 35 s run",
         "1,520 per 35 s run"),
        ("LOD data sent to an unmodded bot",
         "~5,000–5,600 packets · 127–142 MB per run",
         "0 packets · 0 MB (skipped before serialization)"),
        ("LOD traffic for a modded-channel bot at 20 s *",
         "2,766 packets · 68.6 MB",
         "1,710 packets · 36.7 MB  (−38% packets, −46% bytes)"),
        ("Singleplayer generation/sync broadcast",
         "Loopback packet + second decode and Voxy ingest",
         "Skipped when direct Voxy ingest accepted the chunk *"),
        ("Client section decode",
         "PalettedContainerFactory rebuilt for every section",
         "Cached per RegistryAccess · buffers reused"),
        ("World generation",
         "Minecraft vanilla generator + server tickets",
         "Minecraft vanilla generator + server tickets (unchanged)"),
        ("Batch accounting / sync state",
         "In-flight chunks counted as skipped; resend possible",
         "In-flight chunks stay pending; sent chunks marked synced"),
        ("Measurement scope",
         "Real server + headless bot · 3 runs",
         "Real server + headless bot · 3 runs · no GUI/Voxy run"),
    ]

    y = ty + header_h
    for idx, (criterion, before, after) in enumerate(rows):
        fill = ROW_A if idx % 2 == 0 else ROW_B
        is_key = idx == 4
        d.rectangle((tx, y, tx + sum(col_w), y + row_h), fill=fill)
        if is_key:
            d.rectangle((tx, y, tx + 5, y + row_h), fill=GREEN)
        vals = [criterion, before, after]
        cx = tx
        for i, (val, width) in enumerate(zip(vals, col_w)):
            color = TEXT if i == 0 else (BLUE if i == 1 else GREEN)
            bold = is_key or i == 0
            max_w = width - 48
            fnt = fit_font(d, val, 20 if i == 0 else 19, max_w, bold)
            d.text((cx + 24, y + (row_h - fnt.size) // 2 - 2), val, font=fnt, fill=color)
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
    fy = y + 24
    d.rounded_rectangle((70, fy, W - 70, H - 26), radius=16, fill="#0E1728", outline="#1E2C44", width=1)
    d.text((94, fy + 14), "PROTOCOL, NOTES & LIMITS", font=font(18, True), fill=MUTED)
    lines = [
        ("Protocol: fresh copy of one pre-generated template world (seed 424242, view/sim distance 4) per run. Headless Fabric 1.21.11 server (Fabric Loader 0.18.3,", True),
        ("Fabric API 0.141.1, Java 21) plus an unmodded Mineflayer 4.39.1 bot; 35 s window after spawn, then /stop. Throughput = chunks persisted in voxy_gen_*.bin ÷ 35 s.", True),
        ("3 runs per version, sequential on an otherwise idle host; median reported. Values vary with host load and chunk mix; the per-run speedup range was 1.31–1.51×.", False),
        ("* Network rows come from a separate radius-10 test (20 s, 20 active tasks): baseline 2,766 packets / 68,636,941 bytes vs 3.1.0 1,710 packets / 36,746,753 bytes (logged 5 s intervals).", False),
        ("Both network runs completed 464 chunks. A bot that announces voxyworldgenv2:lod_data still receives LOD data; an unmodded client receives none from 3.1.0.", False),
        ("Not measured in a GUI session: singleplayer generation/sync loopback skip (the onChunkLoad refresh path is unchanged) and the cached client palette factory. No live Tellus + Voxy run was done.", False),
        ("Reference only, not like-for-like: VoxyGen 3.0.0 on real Minecraft 26.3 (ACCURATE) 123.4 chunks/s; Voxygen Evolved Tellus offline Rust pipeline 60,594 chunks/s. See docs/benchmark-results.md.", False),
        ("Full protocol, raw runs and reproduction: docs/benchmark-results.md  ·  Based on iSeeEthan/voxy_worldgen_v2  ·  December 24, 2026", False),
    ]
    ly = fy + 42
    for line, important in lines:
        d.text((94, ly), line, font=font(15 if not important else 16), fill=TEXT if important else MUTED)
        ly += 25

    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT, "PNG", optimize=True)
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
