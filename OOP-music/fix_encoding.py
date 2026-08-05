import os
import re

path = r'D:\MUSEEK+\OOP-music\src\com\RightSidebar.fxml'

with open(path, 'r', encoding='utf-8') as f:
    lines = f.readlines()

new_lines = []
for line in lines:
    if 'fx:id="nextTabBtn"' in line:
        line = re.sub(r'text="[^"]*"', 'text="Ti\u1ebfp theo"', line)
    elif 'fx:id="relatedTabBtn"' in line:
        line = re.sub(r'text="[^"]*"', 'text="Li\u00ean quan"', line)
    elif 'textFill="#aaaaaa"' in line and 'Label' in line:
        line = re.sub(r'text="[^"]*"', 'text="\u0110ang ph\u00e1t t\u1eeb"', line)
    elif 'fx:id="sourceNameLbl"' in line:
        line = re.sub(r'text="[^"]*"', 'text="\u00c2m nh\u1ea1c"', line)
    elif 'fx:id="saveQueueBtn"' in line:
        line = re.sub(r'text="[^"]*"', 'text="L\u01b0u"', line)
    
    new_lines.append(line)

with open(path, 'w', encoding='utf-8') as f:
    f.writelines(new_lines)
print('Done!')
