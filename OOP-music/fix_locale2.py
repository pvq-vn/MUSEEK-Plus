import os
import re

for file in [r"D:\MUSEEK+\OOP-music\src\com\MainController.java", r"D:\MUSEEK+\OOP-music\src\com\PlaybackController.java"]:
    if not os.path.exists(file): continue
    with open(file, "r", encoding="utf-8") as f:
        content = f.read()
    
    content = re.sub(r'String\.format\(\s*\"', r'String.format(java.util.Locale.US, "', content)
    content = re.sub(r'String\.format\(\s*\n\s*\"', r'String.format(java.util.Locale.US, \n                                "', content)
    
    with open(file, "w", encoding="utf-8") as f:
        f.write(content)
