import os
import re

path = r"D:\MUSEEK+\OOP-music\src\com\MainController.java"
with open(path, "r", encoding="utf-8") as f:
    content = f.read()

content = re.sub(r'String\s*\.\s*format\(\s*"-fx', r'String.format(java.util.Locale.US, "-fx', content)

with open(path, "w", encoding="utf-8") as f:
    f.write(content)
