import os

path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Replace empty if
content = content.replace('            if (currentUser != null)\n//                 UserManager.getInstance().saveToJSON();\n        }', '            if (currentUser != null) {}\n        }')
content = content.replace('        if (currentUser != null)\n//             UserManager.getInstance().saveToJSON();', '        if (currentUser != null) {}')

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print('Fixed empty ifs')
