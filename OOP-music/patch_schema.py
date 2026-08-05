import os

# 1. HistoryRepository
hr_path = r'd:\MUSEEK+\OOP-music\src\com\users\HistoryRepository.java'
with open(hr_path, 'r', encoding='utf-8') as f:
    hr_content = f.read()
hr_content = hr_content.replace('played_at', 'date_played')
with open(hr_path, 'w', encoding='utf-8') as f:
    f.write(hr_content)
print("Patched HistoryRepository.java")

# 2. PlaylistLibrary
pl_path = r'd:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(pl_path, 'r', encoding='utf-8') as f:
    pl_content = f.read()

old_insert = 'INSERT INTO Playlists (id, name, user_id, privacy, created_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)'
new_insert = 'INSERT INTO playlists (id, name, creator_id, privacy) VALUES (?, ?, ?, ?)'
pl_content = pl_content.replace(old_insert, new_insert)

# loadForUser
old_load = '''"SELECT p.id, p.name, p.user_id AS creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p JOIN Users u ON u.id = p.user_id WHERE p.user_id = ?"'''
new_load = '''"SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p JOIN Users u ON u.id = p.creator_id WHERE p.creator_id = ?"'''
pl_content = pl_content.replace(old_load, new_load)

# loadLikedForUser
old_liked = '''"SELECT p.id, p.name, p.user_id AS creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM User_Liked_Playlists l JOIN Playlists p ON p.id = l.playlist_id " +
                "LEFT JOIN Users u ON u.id = p.user_id WHERE l.user_id = ?"'''
new_liked = '''"SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM User_Liked_Playlists l JOIN Playlists p ON p.id = l.playlist_id " +
                "LEFT JOIN Users u ON u.id = p.creator_id WHERE l.user_id = ?"'''
pl_content = pl_content.replace(old_liked, new_liked)

# deletePlaylist
old_del = '''"DELETE FROM Playlists WHERE id = ? AND user_id = ?"'''
new_del = '''"DELETE FROM Playlists WHERE id = ? AND creator_id = ?"'''
pl_content = pl_content.replace(old_del, new_del)

with open(pl_path, 'w', encoding='utf-8') as f:
    f.write(pl_content)
print("Patched PlaylistLibrary.java")
