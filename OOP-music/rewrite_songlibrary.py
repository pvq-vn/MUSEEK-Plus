import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\SongLibrary.java'
content = '''package com.users;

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

    public void addSong(Song song) {
        // Kiem tra trung lap
        for (Song s : allSongs) {
            if (s.getUrl().equals(song.getUrl())) {
                System.out.println("B\u00e0i h\u00e1t \u0111\u00e3 t\u1ed3n t\u1ea1i: " + song.getTitle());
                return;
            }
        }
        
        // Insert v\u00e0o db
        String query = "INSERT INTO Songs (id, title, artist, album, duration, url, play_count, total_like) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {
            pstmt.setString(1, song.getSongID());
            pstmt.setString(2, song.getTitle());
            pstmt.setString(3, song.getArtist());
            pstmt.setString(4, song.getAlbum());
            pstmt.setDouble(5, song.getDuration());
            pstmt.setString(6, song.getUrl());
            pstmt.setInt(7, song.getPlayCount());
            pstmt.setLong(8, song.getTotalLike());
            
            pstmt.executeUpdate();
            allSongs.add(song);
            System.out.println("\u0110\u00e3 th\u00eam v\u00e0o th\u01b0 vi\u1ec7n: " + song.getTitle());
        } catch (SQLException e) {
            System.err.println("L\u1ed7i l\u01b0u b\u00e0i h\u00e1t v\u00e0o DB: " + e.getMessage());
        }
    }

    public List<Song> getAllSongs() {
        return allSongs;
    }

    public void loadFromDatabase() {
        allSongs.clear();
        String query = "SELECT id, title, artist, album, duration, url, play_count, total_like FROM Songs";
        try (Connection conn = DatabaseConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query);
             ResultSet rs = pstmt.executeQuery()) {
            
            while (rs.next()) {
                Song song = new Song();
                song.setSongID(rs.getString("id"));
                song.setTitle(rs.getString("title"));
                song.setArtist(rs.getString("artist"));
                song.setAlbum(rs.getString("album"));
                song.setDuration(rs.getDouble("duration"));
                song.setUrl(rs.getString("url"));
                song.setPlayCount(rs.getInt("play_count"));
                song.setTotalLike(rs.getLong("total_like"));
                allSongs.add(song);
            }
            System.out.println("\u0110\u00e3 t\u1ea3i " + allSongs.size() + " b\u00e0i h\u00e1t t\u1eeb DB.");
        } catch (SQLException e) {
            System.err.println("L\u1ed7i \u0111\u1ecdc Songs t\u1eeb DB: " + e.getMessage());
        }
    }
}
'''
with open(path, 'w', encoding='utf-8') as f:
    f.write(content)
print("Updated SongLibrary")
