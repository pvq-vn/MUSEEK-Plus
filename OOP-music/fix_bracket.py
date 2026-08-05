import os

path = r'D:\MUSEEK+\OOP-music\src\com\users\PlaylistLibrary.java'
with open(path, 'r', encoding='utf-8') as f:
    content = f.read()

search = '''            System.out.println("Đã tải " + allPlaylists.size() + " playlist từ DB.");
        } catch (SQLException e) {'''

replace = '''            System.out.println("Đã tải " + allPlaylists.size() + " playlist từ DB.");
            }
        } catch (SQLException e) {'''

if search in content:
    content = content.replace(search, replace)
    with open(path, 'w', encoding='utf-8') as f:
        f.write(content)
