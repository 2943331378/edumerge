import re

with open("E:/EduMerge/docs/competition/鸿蒙高校创新赛-Agent赛道-作品说明文档.md", "r", encoding="utf-8") as f:
    content = f.read()

# Replace base64 image with simple file reference
old = re.search(r'!\[EduMerge 综合展示海报\]\(data:image/png;base64,[A-Za-z0-9+/=]+\)', content)
if old:
    content = content.replace(old.group(), "![EduMerge 综合展示海报](海报-综合展示.png)")
    print("Replaced base64 image with file reference")

with open("E:/EduMerge/docs/competition/鸿蒙高校创新赛-Agent赛道-作品说明文档.md", "w", encoding="utf-8") as f:
    f.write(content)

size_kb = len(content.encode("utf-8")) // 1024
print(f"File size: {size_kb} KB")
