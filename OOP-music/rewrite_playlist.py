import os

playlist_path = r'D:\MUSEEK+\OOP-music\src\com\musicPlayer\Playlist.java'

with open(playlist_path, 'r', encoding='utf-8') as f:
    content = f.read()

# Replace addSong
addSong_orig = '''    public void addSong(Song s) {
        if (s != null)
            songs.add(s);
    } // Thêm bài hát vào cu?i Playlist'''

addSong_new = '''    public void addSong(Song s) {
        if (s != null) {
            songs.add(s);
            String query = "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)";
            try (java.sql.Connection conn = com.database.DatabaseConnection.getConnection();
                 java.sql.PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, this.id);
                pstmt.setString(2, s.getSongID());
                pstmt.executeUpdate();
            } catch (java.sql.SQLException e) {
                System.err.println("L\u1ed7i addSong DB: " + e.getMessage());
            }
        }
    } // Thêm bài hát vào cu?i Playlist'''
content = content.replace(addSong_orig, addSong_new)

# Replace insertSong
insertSong_orig = '''    // Thêm bài hát vào v? trí c? th? c?a Playlist
    public void insertSong(Song s, int pos) {
        if (s == null)
            return;
        if (pos <= 0)
            songs.add(0, s);
        else if (pos >= songs.size())
            songs.add(s);
        else
            songs.add(pos, s);
    }'''

insertSong_new = '''    // Thêm bài hát vào v? trí c? th? c?a Playlist
    public void insertSong(Song s, int pos) {
        if (s == null) return;
        if (pos <= 0) songs.add(0, s);
        else if (pos >= songs.size()) songs.add(s);
        else songs.add(pos, s);
        
        String query = "INSERT INTO Playlist_Songs (playlist_id, song_id) VALUES (?, ?)";
        try (java.sql.Connection conn = com.database.DatabaseConnection.getConnection();
             java.sql.PreparedStatement pstmt = conn.prepareStatement(query)) {
            pstmt.setString(1, this.id);
            pstmt.setString(2, s.getSongID());
            pstmt.executeUpdate();
        } catch (java.sql.SQLException e) {
            System.err.println("L\u1ed7i insertSong DB: " + e.getMessage());
        }
    }'''
content = content.replace(insertSong_orig, insertSong_new)

# Replace removeSong
removeSong_orig = '''    public boolean removeSong(Song s) {
        return s != null && songs.remove(s);
    } // B? bài kh?i Playlist'''

removeSong_new = '''    public boolean removeSong(Song s) {
        if (s != null && songs.remove(s)) {
            String query = "DELETE FROM Playlist_Songs WHERE playlist_id = ? AND song_id = ?";
            try (java.sql.Connection conn = com.database.DatabaseConnection.getConnection();
                 java.sql.PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, this.id);
                pstmt.setString(2, s.getSongID());
                pstmt.executeUpdate();
            } catch (java.sql.SQLException e) {
                System.err.println("L\u1ed7i removeSong DB: " + e.getMessage());
            }
            return true;
        }
        return false;
    } // B? bài kh?i Playlist'''
content = content.replace(removeSong_orig, removeSong_new)

# Replace clear
clear_orig = '''    public void clear() {
        songs.clear();
    } // Xóa các bài hát trong Playlist'''

clear_new = '''    public void clear() {
        songs.clear();
        String query = "DELETE FROM Playlist_Songs WHERE playlist_id = ?";
        try (java.sql.Connection conn = com.database.DatabaseConnection.getConnection();
             java.sql.PreparedStatement pstmt = conn.prepareStatement(query)) {
            pstmt.setString(1, this.id);
            pstmt.executeUpdate();
        } catch (java.sql.SQLException e) {
            System.err.println("L\u1ed7i clear DB: " + e.getMessage());
        }
    } // Xóa các bài hát trong Playlist'''
content = content.replace(clear_orig, clear_new)

with open(playlist_path, 'w', encoding='utf-8') as f:
    f.write(content)

print("Updated Playlist")
