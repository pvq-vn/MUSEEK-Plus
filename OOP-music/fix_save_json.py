import os
import re

def process_file(path):
    if not os.path.exists(path):
        return
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()
    
    # We will comment out any lines containing saveToJSON()
    lines = content.split('\n')
    new_lines = []
    for line in lines:
        if 'saveToJSON()' in line and not line.strip().startswith('//'):
            line = '// ' + line
        new_lines.append(line)
        
    with open(path, 'w', encoding='utf-8') as f:
        f.write('\n'.join(new_lines))

process_file(r'D:\MUSEEK+\OOP-music\src\com\Main.java')
process_file(r'D:\MUSEEK+\OOP-music\src\com\MainController.java')
print('Removed saveToJSON() calls.')
