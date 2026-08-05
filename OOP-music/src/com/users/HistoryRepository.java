package com.users;

import com.database.DatabaseConnection;
import com.musicPlayer.Song;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persistence boundary for the User_History and Songs tables. */
public final class HistoryRepository {
    private HistoryRepository() { }

    public static List<Song> loadPlayedSongs(String userId) {
        if (userId == null) return Collections.emptyList();
        String sql = "SELECT s.id, s.title, s.artist, s.album, s.duration, s.file_path, s.play_count, s.total_like " +
                "FROM User_History h JOIN Songs s ON s.id = h.song_id " +
                "WHERE h.user_id = ? ORDER BY h.date_played DESC, h.id DESC LIMIT 100";
        List<Song> songs = new ArrayList<>();
        try (Connection connection = DatabaseConnection.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, userId);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) songs.add(PlaylistLibrary.mapSong(rs));
            }
        } catch (SQLException | NullPointerException e) {
            e.printStackTrace();
            System.err.println("Không thể tải lịch sử nghe: " + e.getMessage());
        }
        return songs;
    }

    /** Writes history and the aggregate play count atomically. */
    public static boolean recordPlay(String userId, Song song) {
        if (userId == null || song == null) return false;
        String deleteHistory = "DELETE FROM User_History WHERE user_id = ? AND song_id = ?";
        String insertHistory = "INSERT INTO User_History (user_id, song_id, date_played) VALUES (?, ?, CURRENT_TIMESTAMP)";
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
            } catch (SQLException e) {
            e.printStackTrace();
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        } catch (SQLException | NullPointerException e) {
            e.printStackTrace();
            System.err.println("Không thể lưu lượt nghe: " + e.getMessage());
            return false;
        }
    }
}
