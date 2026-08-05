import os

path = r'D:\MUSEEK+\OOP-music\src\com\database\TestConnection.java'
if not os.path.exists(path):
    print("TestConnection.java not found.")
else:
    content = '''package com.database;

import java.sql.Connection;
import java.sql.SQLException;

public class TestConnection {
    public static void main(String[] args) {
        System.out.println("Ki\u1ec3m tra k\u1ebft n\u1ed1i Database...");
        try (Connection conn = DatabaseConnection.getConnection()) {
            if (conn != null && !conn.isClosed()) {
                System.out.println("? K\u1ebft n\u1ed1i Database ho\u1ea1t \u0111\u1ed9ng t\u1ed1t!");
            } else {
                System.out.println("? K\u1ebft n\u1ed1i th\u1ea5t b\u1ea1i.");
            }
        } catch (SQLException e) {
            System.err.println("? Exception k\u1ebft n\u1ed1i: " + e.getMessage());
        }
    }
}
'''
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
    print("Updated TestConnection.java.")
