import os

# 1. HistoryRepository
history_repo_path = r'D:\MUSEEK+\OOP-music\src\com\users\HistoryRepository.java'
with open(history_repo_path, 'r', encoding='utf-8') as f:
    hist_content = f.read()

# Revert ?::uuid
hist_content = hist_content.replace('?::uuid', '?')

# Replace setString
hist_content = hist_content.replace('statement.setString(1, userId);', 'statement.setObject(1, java.util.UUID.fromString(userId));')

hist_replace_old = '''                deleteHist.setString(1, userId);
                deleteHist.setString(2, song.getSongID());
                deleteHist.executeUpdate();
                
                history.setString(1, userId);
                history.setString(2, song.getSongID());
                if (history.executeUpdate() != 1) throw new SQLException("Không thể ghi lịch sử nghe");
                
                count.setString(1, song.getSongID());'''
hist_replace_new = '''                deleteHist.setObject(1, java.util.UUID.fromString(userId));
                deleteHist.setObject(2, java.util.UUID.fromString(song.getSongID()));
                deleteHist.executeUpdate();
                
                history.setObject(1, java.util.UUID.fromString(userId));
                history.setObject(2, java.util.UUID.fromString(song.getSongID()));
                if (history.executeUpdate() != 1) throw new SQLException("Không thể ghi lịch sử nghe");
                
                count.setObject(1, java.util.UUID.fromString(song.getSongID()));'''
hist_content = hist_content.replace(hist_replace_old, hist_replace_new)

with open(history_repo_path, 'w', encoding='utf-8') as f:
    f.write(hist_content)


# 2. UserManager
user_manager_path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'
with open(user_manager_path, 'r', encoding='utf-8') as f:
    user_content = f.read()

user_content = user_content.replace('pstmt.setString(1, newUserId);', 'pstmt.setObject(1, java.util.UUID.fromString(newUserId));')
user_content = user_content.replace('pstmt.setString(5, user.getId());', 'pstmt.setObject(5, java.util.UUID.fromString(user.getId()));')

with open(user_manager_path, 'w', encoding='utf-8') as f:
    f.write(user_content)


# 3. PlaylistLibrary
playlist_lib_path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(playlist_lib_path, 'r', encoding='utf-8') as f:
    pl_content = f.read()

# Revert ?::uuid
pl_content = pl_content.replace('?::uuid', '?')

# Replace setString manually where appropriate
pl_content = pl_content.replace('pstmtSongs.setString(1, p.getId());', 'pstmtSongs.setObject(1, java.util.UUID.fromString(p.getId()));')
pl_content = pl_content.replace('pstmt.setString(1, p.getId());', 'pstmt.setObject(1, java.util.UUID.fromString(p.getId()));')
pl_content = pl_content.replace('pstmt.setString(3, p.getCreatorId());', 'pstmt.setObject(3, java.util.UUID.fromString(p.getCreatorId()));')
pl_content = pl_content.replace('songStatement.setString(1, p.getId());', 'songStatement.setObject(1, java.util.UUID.fromString(p.getId()));')
pl_content = pl_content.replace('songStatement.setString(2, song.getSongID());', 'songStatement.setObject(2, java.util.UUID.fromString(song.getSongID()));')
pl_content = pl_content.replace('pstmt.setString(4, playlist.getId());', 'pstmt.setObject(4, java.util.UUID.fromString(playlist.getId()));')
pl_content = pl_content.replace('pstmt.setString(5, playlist.getCreatorId());', 'pstmt.setObject(5, java.util.UUID.fromString(playlist.getCreatorId()));')

pl_delete_old = '''                pstmt.setString(1, playlist.getId());
                pstmt.setString(2, playlist.getCreatorId());'''
pl_delete_new = '''                pstmt.setObject(1, java.util.UUID.fromString(playlist.getId()));
                pstmt.setObject(2, java.util.UUID.fromString(playlist.getCreatorId()));'''
pl_content = pl_content.replace(pl_delete_old, pl_delete_new)

pl_content = pl_content.replace('playlists.setString(1, userId);', 'playlists.setObject(1, java.util.UUID.fromString(userId));')
pl_content = pl_content.replace('songs.setString(1, p.getId());', 'songs.setObject(1, java.util.UUID.fromString(p.getId()));')

pl_setLiked_old = '''                pstmt.setString(1, userId);
                pstmt.setString(2, playlist.getId());
                pstmt.executeUpdate();'''
pl_setLiked_new = '''                pstmt.setObject(1, java.util.UUID.fromString(userId));
                pstmt.setObject(2, java.util.UUID.fromString(playlist.getId()));
                pstmt.executeUpdate();'''
pl_content = pl_content.replace(pl_setLiked_old, pl_setLiked_new)

pl_addSong_old = '''                pstmt.setString(1, playlistId);
                pstmt.setString(2, songId);
                pstmt.executeUpdate();'''
pl_addSong_new = '''                pstmt.setObject(1, java.util.UUID.fromString(playlistId));
                pstmt.setObject(2, java.util.UUID.fromString(songId));
                pstmt.executeUpdate();'''
pl_content = pl_content.replace(pl_addSong_old, pl_addSong_new)

# toggleLikeSong
pl_toggle_old = '''                pstmt.setString(1, userId);
                pstmt.setString(2, songId);
                pstmt.executeUpdate();'''
pl_toggle_new = '''                pstmt.setObject(1, java.util.UUID.fromString(userId));
                pstmt.setObject(2, java.util.UUID.fromString(songId));
                pstmt.executeUpdate();'''
pl_content = pl_content.replace(pl_toggle_old, pl_toggle_new)

with open(playlist_lib_path, 'w', encoding='utf-8') as f:
    f.write(pl_content)

print("Files patched successfully!")
