from __future__ import annotations

import json
import sys
from pathlib import Path
from PIL import Image

ROI = (1320, 1790, 1980, 1900)
MIN_CHANNEL = 160
MAX_SPREAD = 35
MIN_COLUMN_PIXELS = 2
MIN_RUN_WIDTH = 2


def glyph_runs(path: Path) -> list[tuple[int, int]]:
    image = Image.open(path).convert("RGB").crop(ROI)
    pixels = image.load()
    active: list[bool] = []
    for x in range(image.width):
        count = 0
        for y in range(image.height):
            red, green, blue = pixels[x, y]
            if min(red, green, blue) >= MIN_CHANNEL and max(red, green, blue) - min(red, green, blue) <= MAX_SPREAD:
                count += 1
        active.append(count >= MIN_COLUMN_PIXELS)

    runs: list[tuple[int, int]] = []
    start: int | None = None
    for index, present in enumerate(active + [False]):
        if present and start is None:
            start = index
        elif not present and start is not None:
            if index - start >= MIN_RUN_WIDTH:
                runs.append((start, index - 1))
            start = None
    return runs


def same_english_layout(baseline: list[tuple[int, int]], current: list[tuple[int, int]]) -> bool:
    if len(baseline) != 10 or len(current) != len(baseline):
        return False
    return all(abs(left[0] - right[0]) <= 3 and abs(left[1] - right[1]) <= 3 for left, right in zip(baseline, current))


def main() -> int:
    if len(sys.argv) != 3:
        raise SystemExit("usage: d4_title_probe.py BASELINE CURRENT")
    baseline_path, current_path = map(Path, sys.argv[1:])
    baseline = glyph_runs(baseline_path)
    current = glyph_runs(current_path)
    english_persists = same_english_layout(baseline, current)
    print(json.dumps({
        "status": "RED_ENGLISH_PERSISTS" if english_persists else "GREEN_ENGLISH_REMOVED",
        "roi": ROI,
        "baselineRuns": baseline,
        "currentRuns": current,
    }, ensure_ascii=False))
    return 1 if english_persists else 0


if __name__ == "__main__":
    raise SystemExit(main())
