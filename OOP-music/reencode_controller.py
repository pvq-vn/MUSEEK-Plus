import os

path = r'D:\MUSEEK+\OOP-music\src\com\QueueController.java'

with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Write as UTF-8 without BOM
with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print('Done re-encoding QueueController.java!')
