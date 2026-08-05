import os

playlist_lib_path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(playlist_lib_path, 'r', encoding='utf-8') as f:
    playlist_content = f.read()

# 1. addPlaylist UUIDs
addPlaylist_old = '''        String query = "INSERT INTO Playlists (id, name, user_id, privacy, created_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)";'''
addPlaylist_new = '''        String query = "INSERT INTO Playlists (id, name, user_id, privacy, created_at) VALUES (?::uuid, ?, ?::uuid, ?, CURRENT_TIMESTAMP)";'''
playlist_content = playlist_content.replace(addPlaylist_old, addPlaylist_new)

# addPlaylist Playlist_Songs UUIDs
addPlaylist_songs_old = '''                            "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)")) {'''
addPlaylist_songs_new = '''                            "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?::uuid, ?::uuid)")) {'''
playlist_content = playlist_content.replace(addPlaylist_songs_old, addPlaylist_songs_new)

# 2. toggleLikeSong UUIDs
toggleLikeSong_old = '''        String query = like ? "INSERT INTO user_liked_songs (user_id, song_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                            : "DELETE FROM user_liked_songs WHERE user_id = ? AND song_id = ?";'''
toggleLikeSong_new = '''        String query = like ? "INSERT INTO user_liked_songs (user_id, song_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING"
                            : "DELETE FROM user_liked_songs WHERE user_id = ?::uuid AND song_id = ?::uuid";'''
playlist_content = playlist_content.replace(toggleLikeSong_old, toggleLikeSong_new)

# 3. setLiked UUIDs
setLiked_old = '''        String query = liked ? "INSERT INTO User_Liked_Playlists (user_id, playlist_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                : "DELETE FROM User_Liked_Playlists WHERE user_id = ? AND playlist_id = ?";'''
setLiked_new = '''        String query = liked ? "INSERT INTO User_Liked_Playlists (user_id, playlist_id) VALUES (?::uuid, ?::uuid) ON CONFLICT DO NOTHING"
                : "DELETE FROM User_Liked_Playlists WHERE user_id = ?::uuid AND playlist_id = ?::uuid";'''
playlist_content = playlist_content.replace(setLiked_old, setLiked_new)

# 4. addSongToPlaylist UUIDs
addSongToPlaylist_old = '''        String query = "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)";'''
addSongToPlaylist_new = '''        String query = "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?::uuid, ?::uuid)";'''
playlist_content = playlist_content.replace(addSongToPlaylist_old, addSongToPlaylist_new)

# 5. removeSongFromPlaylist UUIDs
removeSongFromPlaylist_old = '''        String query = "DELETE FROM Playlist_Songs WHERE playlist_id = ? AND song_id = ?";'''
removeSongFromPlaylist_new = '''        String query = "DELETE FROM Playlist_Songs WHERE playlist_id = ?::uuid AND song_id = ?::uuid";'''
playlist_content = playlist_content.replace(removeSongFromPlaylist_old, removeSongFromPlaylist_new)


with open(playlist_lib_path, 'w', encoding='utf-8') as f:
    f.write(playlist_content)


history_repo_path = r'D:\MUSEEK+\OOP-music\src\com\users\HistoryRepository.java'
with open(history_repo_path, 'r', encoding='utf-8') as f:
    history_content = f.read()

history_old = '''    public static boolean recordPlay(String userId, Song song) {
        if (userId == null || song == null) return false;
        String insertHistory = "INSERT INTO User_History (user_id, song_id) VALUES (?, ?)";
        String incrementPlayCount = "UPDATE Songs SET play_count = play_count + 1 WHERE id = ?";
        try (Connection connection = DatabaseConnection.getConnection()) {
            if (connection == null) return false;
            connection.setAutoCommit(false);
            try (PreparedStatement history = connection.prepareStatement(insertHistory);
                 PreparedStatement count = connection.prepareStatement(incrementPlayCount)) {
                history.setString(1, userId);
                history.setString(2, song.getSongID());
                if (history.executeUpdate() != 1) throw new SQLException("Không thể ghi lịch sử nghe");
                count.setString(1, song.getSongID());
                if (count.executeUpdate() != 1) throw new SQLException("Không tìm thấy bài hát để tăng lượt nghe");
                connection.commit();
                return true;
            } catch (SQLException e) {'''

history_new = '''    public static boolean recordPlay(String userId, Song song) {
        if (userId == null || song == null) return false;
        String deleteHistory = "DELETE FROM User_History WHERE user_id = ?::uuid AND song_id = ?::uuid";
        String insertHistory = "INSERT INTO User_History (user_id, song_id, played_at) VALUES (?::uuid, ?::uuid, CURRENT_TIMESTAMP)";
        String incrementPlayCount = "UPDATE Songs SET play_count = play_count + 1 WHERE id = ?";
        try (Connection connection = DatabaseConnection.getConnection()) {
            if (connection == null) return false;
            connection.setAutoCommit(false);
            try (PreparedStatement deleteHist = connection.prepareStatement(deleteHistory);
                 PreparedStatement history = connection.prepareStatement(insertHistory);
                 PreparedStatement count = connection.prepareStatement(incrementPlayCount)) {
                
                deleteHist.setString(1, userId);
                deleteHist.setString(2, song.getSongID());
                deleteHist.executeUpdate();
                
                history.setString(1, userId);
                history.setString(2, song.getSongID());
                if (history.executeUpdate() != 1) throw new SQLException("Không thể ghi lịch sử nghe");
                
                count.setString(1, song.getSongID());
                if (count.executeUpdate() != 1) throw new SQLException("Không tìm thấy bài hát để tăng lượt nghe");
                
                connection.commit();
                return true;
            } catch (SQLException e) {'''

history_content = history_content.replace(history_old, history_new)

with open(history_repo_path, 'w', encoding='utf-8') as f:
    f.write(history_content)

print("Files patched successfully!")
