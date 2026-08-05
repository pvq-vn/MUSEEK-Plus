-- 1. Bảng Users
CREATE TABLE Users (
    user_id VARCHAR(50) PRIMARY KEY,
    username VARCHAR(100) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL
);

-- 2. Bảng Songs
CREATE TABLE Songs (
    song_id VARCHAR(50) PRIMARY KEY,
    title VARCHAR(255) NOT NULL,
    artist VARCHAR(255) NOT NULL,
    album VARCHAR(255),
    duration INT,
    file_path VARCHAR(500) NOT NULL,
    play_count INT DEFAULT 0,
    total_likes INT DEFAULT 0
);

-- 3. Bảng Playlists
CREATE TABLE Playlists (
    playlist_id VARCHAR(50) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    owner_id VARCHAR(50) REFERENCES Users(user_id) ON DELETE CASCADE
);

-- 4. Bảng Playlist_Songs (Trung gian)
CREATE TABLE Playlist_Songs (
    playlist_id VARCHAR(50) REFERENCES Playlists(playlist_id) ON DELETE CASCADE,
    song_id VARCHAR(50) REFERENCES Songs(song_id) ON DELETE CASCADE,
    PRIMARY KEY (playlist_id, song_id)
);

-- 5. Bảng User_History
CREATE TABLE User_History (
    history_id SERIAL PRIMARY KEY,
    user_id VARCHAR(50) REFERENCES Users(user_id) ON DELETE CASCADE,
    song_id VARCHAR(50) REFERENCES Songs(song_id) ON DELETE CASCADE,
    played_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);