package com.users;

import com.database.DatabaseConnection;
import com.musicPlayer.Song;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class SongLibrary {
    private static SongLibrary instance;
    private List<Song> allSongs;

    private SongLibrary() {
        allSongs = new ArrayList<>();
        loadFromDatabase(); // Load from PostgreSQL on init
    }

    public static SongLibrary getInstance() {
        if (instance == null) {
            instance = new SongLibrary();
        }
        return instance;
    }

    public boolean addSong(Song song) {
        // Kiem tra trung lap
        for (Song s : allSongs) {
            if (s.getUrl().equals(song.getUrl())) {
                System.out.println("Bài hát đã tồn tại: " + song.getTitle());
                return false;
            }
        }
        
        // Insert vào db
        String query = "INSERT INTO Songs (id, title, artist, album, duration, file_path, play_count, total_like) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return false;
            try (PreparedStatement pstmt = conn.prepareStatement(query)) {
            pstmt.setString(1, song.getSongID());
            pstmt.setString(2, song.getTitle());
            pstmt.setString(3, song.getArtist());
            pstmt.setString(4, song.getAlbum());
            pstmt.setDouble(5, song.getDuration());
            pstmt.setString(6, song.getUrl());
            pstmt.setInt(7, song.getPlayCount());
            pstmt.setLong(8, song.getTotalLike());
            
            if (pstmt.executeUpdate() != 1) return false;
            allSongs.add(song);
            System.out.println("Đã thêm vào thư viện: " + song.getTitle());
            return true;
            }
        } catch (SQLException e) {
            System.err.println("Lỗi lưu bài hát vào DB: " + e.getMessage());
        }
        return false;
    }

    public List<Song> getAllSongs() {
        return allSongs;
    }

    public void loadFromDatabase() {
        allSongs.clear();
        String query = "SELECT id, title, artist, album, duration, file_path, play_count, total_like FROM Songs";
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn == null) return;
            try (PreparedStatement pstmt = conn.prepareStatement(query);
                 ResultSet rs = pstmt.executeQuery()) {
            
            while (rs.next()) {
                Song song = new Song();
                song.setSongID(rs.getString("id"));
                song.setTitle(rs.getString("title"));
                song.setArtist(rs.getString("artist"));
                song.setAlbum(rs.getString("album"));
                song.setDuration(rs.getDouble("duration"));
                song.setUrl(rs.getString("file_path"));
                song.setPlayCount(rs.getInt("play_count"));
                song.setTotalLike(rs.getLong("total_like"));
                allSongs.add(song);
            }
            System.out.println("Đã tải " + allSongs.size() + " bài hát từ DB.");
            }
        } catch (SQLException e) {
            System.err.println("Lỗi đọc Songs từ DB: " + e.getMessage());
        }
    }
}
