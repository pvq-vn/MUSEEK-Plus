import os

for file in [r"D:\MUSEEK+\OOP-music\src\com\MainController.java", r"D:\MUSEEK+\OOP-music\src\com\PlaybackController.java"]:
    if not os.path.exists(file): continue
    with open(file, "r", encoding="utf-8") as f:
        content = f.read()
    
    content = content.replace('String.format("*{-fx', 'String.format(java.util.Locale.US, "*{-fx')
    content = content.replace('String.format("%02d', 'String.format(java.util.Locale.US, "%02d')
    
    with open(file, "w", encoding="utf-8") as f:
        f.write(content)
