"""Return the center of the Android Close app button for the Pixel Launcher ANR only."""
import re
import sys
import xml.etree.ElementTree as ET

nodes = list(ET.parse(sys.argv[1]).iter('node'))
titles = [n for n in nodes if n.get('package') == 'android' and n.get('resource-id') == 'android:id/alertTitle']
buttons = [n for n in nodes if n.get('package') == 'android' and n.get('resource-id') == 'android:id/aerr_close']
if len(titles) != 1 or titles[0].get('text') not in {"Pixel Launcher isn't responding", "Pixel Launcher reagiert nicht"} or len(buttons) != 1:
    raise SystemExit('Unexpected ANR hierarchy; nothing dismissed')
match = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', buttons[0].get('bounds', ''))
if not match:
    raise SystemExit('Missing ANR button bounds')
x1, y1, x2, y2 = map(int, match.groups())
if x1 >= x2 or y1 >= y2:
    raise SystemExit('Empty ANR button bounds')
print((x1 + x2) // 2, (y1 + y2) // 2)
