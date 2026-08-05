-- Xóa bảng cũ đi để làm lại cho chuẩn
DROP TABLE IF EXISTS User_History CASCADE;
DROP TABLE IF EXISTS Playlist_Songs CASCADE;
DROP TABLE IF EXISTS Playlists CASCADE;
DROP TABLE IF EXISTS Songs CASCADE;
DROP TABLE IF EXISTS Users CASCADE;
DROP TABLE IF EXISTS User_Liked_Playlists CASCADE;

-- 1. Bảng Users (Đã bổ sung đủ thông tin)
CREATE TABLE Users (
    id VARCHAR(50) PRIMARY KEY,
    username VARCHAR(100) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    name VARCHAR(100),
    age INT,
    email VARCHAR(100),
    description TEXT
);

-- 2. Bảng Songs (Dùng JSONB để chứa mảng siêu tiện)
CREATE TABLE Songs (
    id VARCHAR(50) PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    artist VARCHAR(255) NOT NULL,
    album VARCHAR(255),
    duration FLOAT,
    genres JSONB, 
    play_count INT DEFAULT 0,
    rating_list JSONB,
    time_stamps JSONB,
    total_like INT DEFAULT 0,
    lyrics JSONB,
    file_path VARCHAR(500) NOT NULL
);

-- 3. Bảng Playlists
CREATE TABLE Playlists (
    id VARCHAR(50) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    creator_id VARCHAR(50) REFERENCES Users(id) ON DELETE CASCADE,
    privacy VARCHAR(50),
    comments JSONB
);

-- 4. Bảng Playlist_Songs (Trung gian cho playlist tự tạo)
CREATE TABLE Playlist_Songs (
    playlist_id VARCHAR(50) REFERENCES Playlists(id) ON DELETE CASCADE,
    song_id VARCHAR(50) REFERENCES Songs(id) ON DELETE CASCADE,
    PRIMARY KEY (playlist_id, song_id)
);

-- 5. Bảng User_Liked_Playlists (Bảng mới để lưu playlist yêu thích)
CREATE TABLE User_Liked_Playlists (
    user_id VARCHAR(50) REFERENCES Users(id) ON DELETE CASCADE,
    playlist_id VARCHAR(50) REFERENCES Playlists(id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, playlist_id)
);

-- 6. Bảng User_History
CREATE TABLE User_History (
    id SERIAL PRIMARY KEY,
    user_id VARCHAR(50) REFERENCES Users(id) ON DELETE CASCADE,
    song_id VARCHAR(50) REFERENCES Songs(id) ON DELETE CASCADE,
    date_played TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);