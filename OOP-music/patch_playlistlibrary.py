import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

new_methods = '''
    public boolean addSongToPlaylist(String playlistId, String songId) {
        if (playlistId == null || songId == null) return false;
        String query = "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, playlistId);
                pstmt.setString(2, songId);
                pstmt.executeUpdate();
                return true;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi thêm bài hát vào playlist: " + e.getMessage());
            return false;
        }
    }

    public boolean removeSongFromPlaylist(String playlistId, String songId) {
        if (playlistId == null || songId == null) return false;
        String query = "DELETE FROM Playlist_Songs WHERE playlist_id = ? AND song_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, playlistId);
                pstmt.setString(2, songId);
                pstmt.executeUpdate();
                return true;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi xóa bài hát khỏi playlist: " + e.getMessage());
            return false;
        }
    }

    public static Song mapSong(ResultSet rs) throws SQLException {'''

if 'addSongToPlaylist' not in content:
    content = content.replace('    public static Song mapSong(ResultSet rs) throws SQLException {', new_methods)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print("PlaylistLibrary.java updated.")
else:
    print("PlaylistLibrary.java already contains the new methods.")
