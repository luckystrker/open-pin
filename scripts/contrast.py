def lum(hexv):
    h = hexv.lstrip('#')
    r, g, b = [int(h[i:i+2], 16) / 255 for i in (0, 2, 4)]
    def f(c):
        return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b)

def contrast(a, b):
    l1, l2 = sorted([lum(a), lum(b)], reverse=True)
    return (l1 + 0.05) / (l2 + 0.05)

for red in ['#E3352B', '#D32F2F', '#C92A20', '#C62828', '#B3261E', '#B71C1C', '#D32A22']:
    print(red, 'white', round(contrast(red, '#FFFFFF'), 2), 'ink', round(contrast(red, '#101417'), 2))
print('--- dark ---')
for red in ['#FF5A4E', '#E3352B', '#FF6B5E', '#C92A20']:
    print(red, 'white', round(contrast(red, '#FFFFFF'), 2), 'ink', round(contrast(red, '#101417'), 2))
