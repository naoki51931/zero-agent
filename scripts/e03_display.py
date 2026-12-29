"""Generate a JVM test from the actual render() text branches, excluding actions."""
from pathlib import Path
from textwrap import dedent, indent

package = Path("com/zeroagent/app")
source = (Path("app/src/main/java") / package / "CharacterDraftActivity.kt").read_text()
template = Path(__file__).with_name("E03DisplayTest.kt.in").read_text()


def excerpt(start, end):
    assert source.count(start) == 1, start
    i = source.index(start)
    return dedent(source[i:source.index(end, i)].rstrip())


blocks = [
    excerpt('        body.addView(label("SeaArt操作状態', '            body.addView(button("X投稿画面'),
    excerpt('            body.addView(label("Xで投稿ボタン', '        body.addView(button("SeaArtダウンロード'),
    excerpt('            val id = row.optString("id")', '            body.addView(label(row.optString("rationale"'),
    excerpt('            if (row.optString("status") == "ready_for_post_review")', '\n        }\n    }'),
]
render = "\n".join(blocks)
assert "button(" not in render and render.count("body.addView(label(") == 5
target = Path("app/src/test/java") / package / "E03DisplayTest.kt"
target.parent.mkdir(parents=True, exist_ok=True)
with target.open("x") as out:
    out.write(template.replace("// RENDER", indent(render, " " * 12)))
