import os

path = r'd:\MUSEEK+\OOP-music\src\com\Main.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

old_path = 'String fxmlPath = "MainLayout.fxml";'
new_path = 'String fxmlPath = "/com/MainLayout.fxml";'

if old_path in content:
    content = content.replace(old_path, new_path)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print("Fixed FXML path.")
else:
    print("Code not found in Main.java.")
