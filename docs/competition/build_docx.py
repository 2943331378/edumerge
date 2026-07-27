# -*- coding: utf-8 -*-
import sys, os, zipfile, shutil, copy, json
sys.stdout.reconfigure(encoding='utf-8')
from lxml import etree
from docx import Document
from docx.shared import Pt
from docx.oxml.ns import qn

W = 'http://schemas.openxmlformats.org/wordprocessingml/2006/main'

def get_text(elem):
    if elem.tag == f'{{{W}}}tbl':
        # Check first cell
        rows = elem.findall(f'{{{W}}}tr')
        if rows:
            cells = rows[0].findall(f'{{{W}}}tc')
            if cells:
                return ''.join(t.text or '' for t in cells[0].iter(f'{{{W}}}t'))
        return '[TABLE]'
    return ''.join(t.text or '' for t in elem.iter(f'{{{W}}}t'))

# === STEP 1: Parse template ===
src = "C:/Users/ASUS/AppData/Local/Temp/fresh_template.docx"
work = "C:/Users/ASUS/AppData/Local/Temp/docx_v2"
if os.path.exists(work):
    shutil.rmtree(work)
os.makedirs(work)
with zipfile.ZipFile(src, 'r') as z:
    z.extractall(work)

parser = etree.XMLParser(encoding='utf-8')
tree = etree.parse(os.path.join(work, "word", "document.xml"), parser)
body = tree.getroot().find(f'{{{W}}}body')
all_elems = list(body)

# === STEP 2: Find boundaries ===
# intro_start = the "介绍文档" heading paragraph
# intro_end = the first paragraph/table AFTER the intro content (not part of intro)
# We need to find the old intro content's end. Look for "参赛团队信息表" table or "原创性声明"
intro_start = None
intro_content_start = None
team_table_idx = None
orig_decl_idx = None

for i, elem in enumerate(all_elems):
    text = get_text(elem)
    if elem.tag != f'{{{W}}}p':
        continue
    if intro_start is None and '介绍文档' in text and '提交规范' not in text and i > 50:
        intro_start = i
        intro_content_start = i + 1
    if '参赛团队信息表' in text and i > (intro_start or 0):
        team_table_idx = i
        break
    if '郑重声明' in text and i > (intro_start or 0):
        orig_decl_idx = i
        break

# The end of intro content is right before the team table or originality declaration
intro_end = team_table_idx if team_table_idx else orig_decl_idx
assert intro_start is not None, "intro start not found"
assert intro_end is not None, "intro end (team table) not found"

print(f"Intro: start={intro_start}, end={intro_end}, removing {intro_end - intro_content_start} elements")

# === STEP 3: Remove only the old intro content ===
to_remove = list(range(intro_content_start, intro_end))
for idx in reversed(to_remove):
    body.remove(all_elems[idx])
print(f"Removed {len(to_remove)} old intro elements")
intro_elem = all_elems[intro_start]

# === STEP 4: Build new content ===
with open("E:/EduMerge/docs/competition/intro_content.json", "r", encoding="utf-8") as f:
    data = json.load(f)

td = Document()
style = td.styles['Normal']
style.font.name = '宋体'
style.font.size = Pt(10.5)

def ap(text, bold=False, size=Pt(10.5)):
    p = td.add_paragraph()
    run = p.add_run(text)
    run.font.size = size
    run.font.name = '宋体'
    run._element.rPr.rFonts.set(qn('w:eastAsia'), '宋体')
    run.bold = bold
    return p

for item in data:
    ap(item["text"], bold=item.get("bold", False), size=Pt(item.get("size", 10.5)))

tmp = "C:/Users/ASUS/AppData/Local/Temp/temp_v2.docx"
td.save(tmp)

with zipfile.ZipFile(tmp) as z:
    tx = z.read("word/document.xml")
tt = etree.fromstring(tx)
tb = tt.find(f'{{{W}}}body')
new_ps = tb.findall(f'{{{W}}}p')

# Insert after intro header
for elem in reversed(new_ps):
    intro_elem.addnext(copy.deepcopy(elem))
print(f"Inserted {len(new_ps)} new paragraphs")

# === STEP 5: Save ===
tree.write(os.path.join(work, "word", "document.xml"), xml_declaration=True, encoding='utf-8')

out = "E:/EduMerge/docs/competition/01-作品说明文档-智融.docx"
if os.path.exists(out):
    os.remove(out)
with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zo:
    for rd, ds, fs in os.walk(work):
        for f in fs:
            fp = os.path.join(rd, f)
            an = os.path.relpath(fp, work).replace('\\', '/')
            zo.write(fp, an)

print(f"Saved: {out}")

# Quick verify
with zipfile.ZipFile(out) as z:
    vx = z.read("word/document.xml")
vt = etree.fromstring(vx)
vb = vt.find(f'{{{W}}}body')
count = 0
for elem in vb:
    text = get_text(elem).strip()
    if text:
        count += 1
        snippet = text[:80].replace('\n', ' ')
        if count <= 5 or '团队' in text or '原创' in text or '格式' in text or 'EduMerge' in text:
            print(f"  [{snippet}]")
print(f"Total top-level elements: {len(list(vb))}")
