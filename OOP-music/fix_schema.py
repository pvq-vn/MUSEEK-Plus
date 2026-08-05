import os

def replace_in_file(path, replacements):
    if not os.path.exists(path):
        return
    with open(path, 'r', encoding='utf-8') as f:
        content = f.read()
    
    for old_str, new_str in replacements:
        content = content.replace(old_str, new_str)
        
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)

# SongLibrary.java replacements
song_lib_replacements = [
    ('duration, url, play_count', 'duration, file_path, play_count'),
    ('rs.getString("url")', 'rs.getString("file_path")')
]
replace_in_file(r'D:\MUSEEK+\OOP-music\src\com\users\SongLibrary.java', song_lib_replacements)

# PlaylistLibrary.java replacements
playlist_lib_replacements = [
    ('name, creator, description', 'name, creator_id, description'),
    ('rs.getString("creator")', 'rs.getString("creator_id")'),
    ('s.duration, s.url, s.play_count', 's.duration, s.file_path, s.play_count'),
    ('rsSongs.getString("url")', 'rsSongs.getString("file_path")')
]
replace_in_file(r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java', playlist_lib_replacements)

print("Schema columns updated in Java files.")
