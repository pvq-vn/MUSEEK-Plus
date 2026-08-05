import os
import re

main_layout_path = r'D:\MUSEEK+\OOP-music\src\com\MainLayout.fxml'
with open(main_layout_path, 'r', encoding='utf-8') as f:
    content = f.read()

match = re.search(r'(<center>.*?)(<StackPane fx:id="discContainer".*?</StackPane>)(.*?</center>)', content, re.DOTALL)

if match:
    center_block = match.group(2)
    
    center_fxml = '''<?xml version="1.0" encoding="UTF-8"?>

<?import javafx.geometry.Insets?>
<?import javafx.scene.image.Image?>
<?import javafx.scene.image.ImageView?>
<?import javafx.scene.layout.BorderPane?>
<?import javafx.scene.layout.StackPane?>
<?import javafx.scene.shape.Circle?>

''' + center_block.replace('<StackPane fx:id="discContainer"', '<StackPane xmlns="http://javafx.com/javafx/21" xmlns:fx="http://javafx.com/fxml/1" fx:controller="com.CenterContentController" fx:id="discContainer"')

    with open(r'D:\MUSEEK+\OOP-music\src\com\CenterContent.fxml', 'w', encoding='utf-8') as f:
        f.write(center_fxml)
    
    new_content = content[:match.start()] + match.group(1) + '<fx:include fx:id="centerContent" source="CenterContent.fxml" BorderPane.alignment="CENTER" />\n     ' + match.group(3) + content[match.end():]
    
    with open(main_layout_path, 'w', encoding='utf-8') as f:
        f.write(new_content)
    
    print('Center block extracted.')
else:
    print('Could not find center block.')
