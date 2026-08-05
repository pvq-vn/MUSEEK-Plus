package com;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.SQLException;

public class CreateTable {
    public static void main(String[] args) {
        String url = "jdbc:postgresql://localhost:5432/museek_db";
        String user = "postgres";
        String pass = "268606";
        try (Connection conn = DriverManager.getConnection(url, user, pass);
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("CREATE TABLE IF NOT EXISTS user_liked_songs (user_id VARCHAR(255), song_id VARCHAR(255), PRIMARY KEY(user_id, song_id))");
            System.out.println("Table user_liked_songs created successfully.");
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }
}
