"""Offline synthetic constraints for the home mode buttons. Run from repo root."""
import re
from pathlib import Path

source = Path("app/src/main/java/com/zeroagent/app/MainActivity.kt").read_text()
prefix, section = source.split('Text("操作モード: $mode")')
assert ".padding(20.dp).verticalScroll(" in prefix
section = section.split("HorizontalDivider()")[0]
assert re.findall(r'Text\("([^"]+)"\)', section) == ["AI", "人間", "HYBRID"]
assert "horizontalArrangement = Arrangement.spacedBy(8.dp)" in section


def layout(window, scale, flow):
    # dp fixture, not Android font metrics. M3 minimum 64, padding 24 each side.
    # Sample label advances at 14sp: 1, 2 and 3.5 em.
    available = window - 40
    line = x = 0
    bounds = []
    for advance in (14, 28, 49):
        width = max(64, 48 + advance * scale)
        if flow and x + width > available:
            line += 1
            x = 0
        measured = max(0, min(width, available - x))
        bounds.append((line, x, measured))
        x += measured + 8
    return bounds


for window, scale, lines in [(176, 1, [0, 1, 2]), (216, 2, [0, 1, 2]), (412, 1, [0, 0, 0])]:
    old = layout(window, scale, False)
    actual = layout(window, scale, section.strip().startswith("FlowRow("))
    print(window, scale, old, actual)
    if window == 412:
        assert actual == old
    else:
        assert old[-1][2] == 0
    assert [line for line, _, _ in actual] == lines
    for (_, x, width), advance in zip(actual, (14, 28, 49)):
        assert width >= max(64, 48 + advance * scale)
        assert x + width <= window - 40
