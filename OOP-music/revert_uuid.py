import os
import re

files = [
    r'D:\MUSEEK+\OOP-music\src\com\users\HistoryRepository.java',
    r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java',
    r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
]

for file_path in files:
    with open(file_path, 'r', encoding='utf-8') as f:
        content = f.read()

    # Revert ?::uuid just in case
    content = content.replace('?::uuid', '?')

    # Revert setObject(idx, java.util.UUID.fromString(var)) back to setString(idx, var)
    content = re.sub(r'\.setObject\(([^,]+),\s*java\.util\.UUID\.fromString\(([^)]+)\)\)', r'.setString(\1, \2)', content)

    with open(file_path, 'w', encoding='utf-8') as f:
        f.write(content)

print("Reverted UUID changes.")
