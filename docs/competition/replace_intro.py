# -*- coding: utf-8 -*-
import sys, json
sys.stdout.reconfigure(encoding='utf-8')
from docx import Document
from docx.shared import Pt
from docx.oxml.ns import qn

# Read content from JSON
with open("E:/EduMerge/docs/competition/intro_content.json", "r", encoding="utf-8") as f:
    data = json.load(f)

doc = Document("E:/EduMerge/docs/competition/01-作品说明文档-智融.docx")

# Find paragraphs
intro_start = None
format_start = None
for i, p in enumerate(doc.paragraphs):
    t = p.text.strip()
    # The "（3）介绍文档" heading — list label is separate, text is "介绍文档"
    # It's preceded by the design section content (说明 paragraph)
    if t == "介绍文档" and intro_start is None and i > 1:
        prev = doc.paragraphs[i-1].text.strip()
        if "说明" in prev and "图" in prev:
            intro_start = i
            print(f"Found intro_start at paragraph {i}: '{t}' (prev: '{prev[:50]}...')")
    if "二、格式及其他要求" in t:
        format_start = i
        print(f"Found format_start at paragraph {i}: '{t}'")
        break

assert intro_start is not None, f"intro_start not found. Checked {len(doc.paragraphs)} paragraphs."
assert format_start is not None, "format_start not found"

# Remove old paragraphs between intro_start+1 and format_start
to_remove = []
for i in range(intro_start + 1, format_start):
    to_remove.append(doc.paragraphs[i]._element)
for elem in to_remove:
    elem.getparent().remove(elem)
print(f"Removed {len(to_remove)} old paragraphs")

def mkp(text, bold=False, size=Pt(10.5)):
    p = doc.add_paragraph()
    run = p.add_run(text)
    run.font.size = size
    run.font.name = '宋体'
    run._element.rPr.rFonts.set(qn('w:eastAsia'), '宋体')
    run.bold = bold
    return p

ref = doc.paragraphs[intro_start]._element
new_paras = []

for item in data:
    text = item["text"]
    bold = item.get("bold", False)
    size = item.get("size", 10.5)
    new_paras.append(mkp(text, bold=bold, size=Pt(size)))

# Insert in reverse order after the intro header
for p in reversed(new_paras):
    ref.addnext(p._element)

print(f"Inserted {len(new_paras)} new paragraphs")

doc.save("E:/EduMerge/docs/competition/01-作品说明文档-智融.docx")
print("Done")
