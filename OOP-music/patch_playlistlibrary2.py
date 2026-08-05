import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

add_playlist_old = '''    public boolean addPlaylist(Playlist p) {
        if (allPlaylists == null) allPlaylists = new ArrayList<>();
        if (p == null || p.getCreatorId() == null) return false;
        
        String query = "INSERT INTO Playlists (id, name, creator_id, description, privacy) VALUES (?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {
            pstmt.setString(1, p.getId());
            pstmt.setString(2, p.getName());
            pstmt.setString(3, p.getCreatorId());
            pstmt.setString(4, p.getDescription());
            pstmt.setString(5, p.getPrivacy());
            pstmt.executeUpdate();
            p.setPersisted(true);
            allPlaylists.add(p);
            for (Song song : new ArrayList<>(p.getSongs())) {
                try (PreparedStatement songStatement = conn.prepareStatement(
                        "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)")) {
                    songStatement.setString(1, p.getId());
                    songStatement.setString(2, song.getSongID());
                    songStatement.executeUpdate();
                }
            }
            return true;
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi addPlaylist DB: " + e.getMessage());
            return false;
        }
    }'''

add_playlist_new = '''    public boolean addPlaylist(Playlist p) {
        if (allPlaylists == null) allPlaylists = new ArrayList<>();
        if (p == null || p.getCreatorId() == null) return false;
        
        String query = "INSERT INTO Playlists (id, name, user_id, privacy, created_at) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, p.getId());
                pstmt.setString(2, p.getName());
                pstmt.setString(3, p.getCreatorId());
                pstmt.setString(4, p.getPrivacy() != null ? p.getPrivacy() : "public");
                pstmt.executeUpdate();
                p.setPersisted(true);
                allPlaylists.add(p);
                for (Song song : new ArrayList<>(p.getSongs())) {
                    try (PreparedStatement songStatement = conn.prepareStatement(
                            "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)")) {
                        songStatement.setString(1, p.getId());
                        songStatement.setString(2, song.getSongID());
                        songStatement.executeUpdate();
                    }
                }
                return true;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi addPlaylist DB: " + e.getMessage());
            return false;
        }
    }'''

content = content.replace(add_playlist_old, add_playlist_new)

# Add toggleLikeSong
toggleLikeSong = '''
    public boolean toggleLikeSong(String userId, String songId, boolean like) {
        if (userId == null || songId == null) return false;
        String query = like ? "INSERT INTO user_liked_songs (user_id, song_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                            : "DELETE FROM user_liked_songs WHERE user_id = ? AND song_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, userId);
                pstmt.setString(2, songId);
                pstmt.executeUpdate();
                return true;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi toggleLikeSong DB: " + e.getMessage());
            return false;
        }
    }
'''
if 'toggleLikeSong' not in content:
    # insert before mapSong
    content = content.replace('    public static Song mapSong', toggleLikeSong + '\n    public static Song mapSong')


with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print("PlaylistLibrary patched successfully")
