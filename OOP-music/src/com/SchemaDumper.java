package com;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;

public class SchemaDumper {
    public static void main(String[] args) {
        String url = "jdbc:postgresql://localhost:5432/museek_db";
        String user = "postgres";
        String pass = "268606";
        try (Connection conn = DriverManager.getConnection(url, user, pass)) {
            DatabaseMetaData metaData = conn.getMetaData();
            
            String[] tables = {"user_history", "playlists", "user_liked_songs", "users", "songs"};
            System.out.println("=== ACTUAL DB SCHEMA ===");
            for (String t : tables) {
                System.out.println("TABLE: " + t);
                try (ResultSet rs = metaData.getColumns(null, null, t, null)) {
                    boolean found = false;
                    while (rs.next()) {
                        found = true;
                        System.out.println("  - " + rs.getString("COLUMN_NAME") + " (" + rs.getString("TYPE_NAME") + ")");
                    }
                    if (!found) {
                        System.out.println("  (Table not found or no columns)");
                    }
                }
            }
            System.out.println("========================");
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }
}
