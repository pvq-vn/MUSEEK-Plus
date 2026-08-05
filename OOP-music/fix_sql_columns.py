import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\UserManager.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

# Replace findUser query
content = content.replace(
    'SELECT user_id, username, password_hash FROM Users WHERE username = LOWER(?)',
    'SELECT id, username, password_hash FROM Users WHERE username = LOWER(?)'
)

# Replace result set extraction
content = content.replace(
    'user.setId(rs.getString("user_id"));',
    'user.setId(rs.getString("id"));'
)

# Replace register query
content = content.replace(
    'INSERT INTO Users (user_id, username, password_hash) VALUES (?, LOWER(?), ?)',
    'INSERT INTO Users (id, username, password_hash) VALUES (?, LOWER(?), ?)'
)

with open(path, 'w', encoding='utf-8') as f:
    f.write(content)

print('Updated SQL queries in UserManager.java successfully.')
