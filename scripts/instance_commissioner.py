from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

src = r'app-v2\design\fonts\commissioner-variable.ttf'
for name, weight in [('regular', 400), ('medium', 500), ('semibold', 600), ('bold', 700)]:
    font = TTFont(src)
    instantiateVariableFont(font, {'wght': weight, 'slnt': 0, 'FLAR': 0, 'VOLM': 0}, inplace=True)
    out = rf'app-v2\ui\src\main\res\font\commissioner_{name}.ttf'
    font.save(out)
    print(out)
