package com.users;

import com.musicPlayer.Playlist;
import com.musicPlayer.Song;
import com.database.DatabaseConnection;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

// Load dữ liệu từ PostgreSQL
public class PlaylistLibrary {
    private static PlaylistLibrary instance;
    private List<Playlist> allPlaylists;

    private PlaylistLibrary() {
        allPlaylists = new ArrayList<>();
        loadFromDatabase();
    }

    public static PlaylistLibrary getInstance() {
        if (instance == null) instance = new PlaylistLibrary();
        return instance;
    }

    public void loadFromDatabase() {
        allPlaylists.clear();
        String queryPlaylists = "SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p LEFT JOIN Users u ON u.id = p.creator_id";
        String querySongs = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.file_path, s.play_count, s.total_like " +
                            "FROM Songs s JOIN Playlist_Songs ps ON s.id = ps.song_id WHERE ps.playlist_id = ?";
                            
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return;
            try (PreparedStatement pstmt = conn.prepareStatement(queryPlaylists);
                 ResultSet rs = pstmt.executeQuery()) {
             
            while (rs.next()) {
                Playlist p = new Playlist(rs.getString("name"));
                p.setId(rs.getString("id"));
                p.setCreatorId(rs.getString("creator_id"));
                p.setCreator(rs.getString("creator_name") != null ? rs.getString("creator_name") : "Hệ thống");
                p.setDescription(rs.getString("description"));
                p.setPrivacy(rs.getString("privacy"));
                p.setPersisted(true);
                
                // Fetch songs for this playlist
                try (PreparedStatement pstmtSongs = conn.prepareStatement(querySongs)) {
                    pstmtSongs.setString(1, p.getId());
                    try (ResultSet rsSongs = pstmtSongs.executeQuery()) {
                        List<Song> songs = new ArrayList<>();
                        while (rsSongs.next()) {
                            songs.add(mapSong(rsSongs));
                        }
                        p.setSongs(songs);
                    }
                }
                allPlaylists.add(p);
            }
            System.out.println("Đã tải " + allPlaylists.size() + " playlist từ DB.");
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi đọc playlists từ DB: " + e.getMessage());
        }
    }

    public List<Playlist> getAllPlaylists() {
        return allPlaylists;
    }
    
    public boolean addPlaylist(Playlist p) {
        System.out.println("DEBUG - addPlaylist() called");
        if (p != null) {
            System.out.println("DEBUG - p.getCreatorId(): " + p.getCreatorId());
            System.out.println("DEBUG - p.getCreator(): " + p.getCreator());
            System.out.println("DEBUG - p.getName(): " + p.getName());
        }
        if (allPlaylists == null) allPlaylists = new ArrayList<>();
        if (p == null || p.getCreatorId() == null) return false;
        
        String query = "INSERT INTO playlists (id, name, creator_id, privacy) VALUES (?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, p.getId());
                pstmt.setString(2, p.getName());
                pstmt.setString(3, p.getCreatorId());
                pstmt.setString(4, p.getPrivacy() != null ? p.getPrivacy() : "public");
                System.out.println("Chuẩn bị INSERT");
                pstmt.executeUpdate();
                System.out.println("INSERT thành công");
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
            System.err.println("DEBUG - SQLException occurred!");
            System.err.println("DEBUG - e.getMessage(): " + e.getMessage());
            System.err.println("DEBUG - e.getSQLState(): " + e.getSQLState());
            e.printStackTrace();
            System.err.println("Lỗi addPlaylist DB: " + e.getMessage());
            return false;
        }
    }

    public boolean updatePlaylist(Playlist playlist) {
        if (playlist == null || !playlist.isPersisted()) return false;
        String query = "UPDATE Playlists SET name = ?, description = ?, privacy = ? WHERE id = ? AND creator_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, playlist.getName());
                pstmt.setString(2, playlist.getDescription());
                pstmt.setString(3, playlist.getPrivacy());
                pstmt.setString(4, playlist.getId());
                pstmt.setString(5, playlist.getCreatorId());
                return pstmt.executeUpdate() == 1;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi cập nhật playlist DB: " + e.getMessage());
            return false;
        }
    }

    public boolean deletePlaylist(Playlist playlist) {
        if (playlist == null || !playlist.isPersisted()) return false;
        String query = "DELETE FROM Playlists WHERE id = ? AND creator_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, playlist.getId());
                pstmt.setString(2, playlist.getCreatorId());
                boolean deleted = pstmt.executeUpdate() == 1;
                if (deleted) allPlaylists.removeIf(item -> item.getId().equals(playlist.getId()));
                return deleted;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi xóa playlist DB: " + e.getMessage());
            return false;
        }
    }

    public List<Playlist> loadForUser(String userId) {
        if (userId == null) return new ArrayList<>();
        return loadByUserQuery("SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM Playlists p JOIN Users u ON u.id = p.creator_id WHERE p.creator_id = ?", userId);
    }

    public List<Playlist> loadLikedForUser(String userId) {
        return loadByUserQuery("SELECT p.id, p.name, p.creator_id, u.username AS creator_name, p.description, p.privacy " +
                "FROM User_Liked_Playlists l JOIN Playlists p ON p.id = l.playlist_id " +
                "LEFT JOIN Users u ON u.id = p.creator_id WHERE l.user_id = ?", userId);
    }

    private List<Playlist> loadByUserQuery(String playlistQuery, String userId) {
        List<Playlist> result = new ArrayList<>();
        String songQuery = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.file_path, s.play_count, s.total_like " +
                "FROM Songs s JOIN Playlist_Songs ps ON s.id = ps.song_id WHERE ps.playlist_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return result;
            try (PreparedStatement playlists = conn.prepareStatement(playlistQuery)) {
                playlists.setString(1, userId);
                try (ResultSet rs = playlists.executeQuery()) {
                    while (rs.next()) {
                        Playlist p = new Playlist(rs.getString("name"));
                        p.setId(rs.getString("id"));
                        p.setCreatorId(rs.getString("creator_id"));
                        p.setCreator(rs.getString("creator_name") != null ? rs.getString("creator_name") : "Hệ thống");
                        p.setDescription(rs.getString("description"));
                        p.setPrivacy(rs.getString("privacy"));
                        p.setPersisted(true);
                        try (PreparedStatement songs = conn.prepareStatement(songQuery)) {
                            songs.setString(1, p.getId());
                            try (ResultSet songRows = songs.executeQuery()) {
                                List<Song> playlistSongs = new ArrayList<>();
                                while (songRows.next()) playlistSongs.add(mapSong(songRows));
                                p.setSongs(playlistSongs);
                            }
                        }
                        result.add(p);
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi tải playlist của user: " + e.getMessage());
        }
        return result;
    }

    public boolean setLiked(String userId, Playlist playlist, boolean liked) {
        if (userId == null || playlist == null || !playlist.isPersisted()) return false;
        String query = liked ? "INSERT INTO User_Liked_Playlists (user_id, playlist_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                : "DELETE FROM User_Liked_Playlists WHERE user_id = ? AND playlist_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, userId);
                pstmt.setString(2, playlist.getId());
                pstmt.executeUpdate();
                return true;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            System.err.println("Lỗi lưu trạng thái thích playlist: " + e.getMessage());
            return false;
        }
    }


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
            e.printStackTrace();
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
            e.printStackTrace();
            System.err.println("Lỗi xóa bài hát khỏi playlist: " + e.getMessage());
            return false;
        }
    }


    public boolean toggleLikeSong(String userId, String songId, boolean like) {
        System.out.println("DEBUG toggleLikeSong called");
        System.out.println("DEBUG userId = " + userId);
        System.out.println("DEBUG songId = " + songId);
        System.out.println("DEBUG like = " + like);
        if (userId == null || songId == null) {
            System.out.println("DEBUG return false because parameter is null");
            return false;
        }
        String query = like ? "INSERT INTO user_liked_songs (user_id, song_id) VALUES (?, ?) ON CONFLICT DO NOTHING"
                            : "DELETE FROM user_liked_songs WHERE user_id = ? AND song_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
                pstmt.setString(1, userId);
                pstmt.setString(2, songId);
                System.out.println("DEBUG chuẩn bị INSERT/DELETE");
                pstmt.executeUpdate();
                System.out.println("DEBUG executeUpdate thành công");
                return true;
            }
        } catch (SQLException e) {
            System.out.println("DEBUG SQLException: " + e.getMessage());
            System.out.println("DEBUG SQLState: " + e.getSQLState());
            e.printStackTrace();
            System.err.println("Lỗi toggleLikeSong DB: " + e.getMessage());
            return false;
        }
    }

    public static Song mapSong(ResultSet rs) throws SQLException {
        Song song = new Song();
        song.setSongID(rs.getString("id"));
        song.setTitle(rs.getString("title"));
        song.setArtist(rs.getString("artist"));
        song.setAlbum(rs.getString("album"));
        song.setDuration(rs.getDouble("duration"));
        song.setUrl(rs.getString("file_path"));
        song.setPlayCount(rs.getInt("play_count"));
        song.setTotalLike(rs.getLong("total_like"));
        return song;
    }

    public Playlist loadFavoritesForUser(String userId) {
        Playlist favPlaylist = new Playlist("Favorites");
        favPlaylist.setDescription("Bài hát đã thả tim");
        String songQuery = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.file_path, s.play_count, s.total_like " +
                "FROM Songs s JOIN user_liked_songs uls ON s.id = uls.song_id WHERE uls.user_id = ?";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return favPlaylist;
            try (PreparedStatement pstmt = conn.prepareStatement(songQuery)) {
                pstmt.setString(1, userId);
                try (ResultSet rs = pstmt.executeQuery()) {
                    while (rs.next()) {
                        favPlaylist.addSong(mapSong(rs));
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return favPlaylist;
    }
}
