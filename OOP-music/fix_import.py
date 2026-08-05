import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

old_code = '''        Playlist favorites = playlists.loadFavoritesForUser(user.getId());'''
new_code = '''        com.musicPlayer.Playlist favorites = playlists.loadFavoritesForUser(user.getId());'''

if old_code in content:
    content = content.replace(old_code, new_code)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print("Fixed import issue.")
else:
    print("Code not found!")
