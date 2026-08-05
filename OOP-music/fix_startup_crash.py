import os

def patch_song_library():
    path = r'D:\MUSEEK+\OOP-music\src\com\users\SongLibrary.java'
    if not os.path.exists(path):
        print("SongLibrary.java not found.")
        return
        
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()
        
    if 'loadLibrary(User' in content and 'user == null' not in content:
        lines = content.split('\n')
        for i, line in enumerate(lines):
            if 'loadLibrary(User' in line:
                lines.insert(i+1, '        if (user == null) { return; }')
                break
        with open(path, 'w', encoding='utf-8') as f:
            f.write('\n'.join(lines))
        print("Patched SongLibrary.java")
    else:
        print("SongLibrary.java does not have loadLibrary(User user) or already patched.")

def patch_main_controller():
    path = r'D:\MUSEEK+\OOP-music\src\com\MainController.java'
    if not os.path.exists(path):
        print("MainController.java not found.")
        return
        
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()
        
    # Find the initialize method
    init_start = content.find('public void initialize(')
    if init_start == -1:
        print("initialize method not found in MainController.java")
        return
        
    # Find caiDatBackend(); inside initialize
    caiDat_pos = content.find('caiDatBackend();', init_start)
    if caiDat_pos != -1 and caiDat_pos - init_start < 2000:
        if 'getCurrentUser() != null' not in content[caiDat_pos-100:caiDat_pos]:
            content = content[:caiDat_pos] + 'if (com.users.UserManager.getInstance().getCurrentUser() != null) {\n            caiDatBackend();\n        }' + content[caiDat_pos+len('caiDatBackend();'):]
            print("Patched caiDatBackend() in initialize()")
            
    # Need to re-find initialize because the index shifted
    init_start = content.find('public void initialize(')
    hienThi_pos = content.find('hienThiManHinhHome();', init_start)
    if hienThi_pos != -1 and hienThi_pos - init_start < 2000:
        if 'getCurrentUser() != null' not in content[hienThi_pos-100:hienThi_pos]:
            content = content[:hienThi_pos] + 'if (com.users.UserManager.getInstance().getCurrentUser() != null) {\n            hienThiManHinhHome();\n        }' + content[hienThi_pos+len('hienThiManHinhHome();'):]
            print("Patched hienThiManHinhHome() in initialize()")

    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)

if __name__ == "__main__":
    patch_song_library()
    patch_main_controller()
