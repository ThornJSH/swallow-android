"""동글 제비 그림을 안드로이드 벡터로 바꾸는 도구. Turns the swallow character into Android vector drawables.

Needs: pip install shapely svgpathtools. Run from the project folder: python3 design/make.py
Every picture of the bird in the app comes from here, so that the look stays the same everywhere.
"""
import math, os, re
from xml.etree import ElementTree
import shapely, shapely.affinity
from shapely.geometry import Point, Polygon
from svgpathtools import parse_path

OUT = 'app/src/main/res/drawable/'
NAVY, BLUE, LIGHT, CREAM, RUST, YELLOW, PINK = '#17294F', '#3F6FC4', '#6F9BE6', '#FFF6EA', '#E2603A', '#F7B733', '#FF9D94'
SKY_TOP, SKY = '#CBE7FA', '#BFE0F7'
OUTLINE = 5  # the white sticker edge, in drawing units
WING = {'idle': 12, 'listening': -14, 'thinking': 6, 'pressing': 30, 'done': -48, 'asking': -8, 'paused': 22}

# The drawing: a list of (path, fill, stroke, width, alpha) and ('group', degrees, x, y, [children]).
def path(d, fill=None, stroke=None, width=0, alpha=1): return (d, fill, stroke, width, alpha)
def oval(x, y, rx, ry, fill, alpha=1):
    return path(f'M{x-rx:g},{y:g} A{rx:g},{ry:g} 0 1,0 {x+rx:g},{y:g} A{rx:g},{ry:g} 0 1,0 {x-rx:g},{y:g}Z', fill, alpha=alpha)
def star(x, y, r):
    return path(f'M{x},{y-r} Q{x},{y} {x+r},{y} Q{x},{y} {x},{y+r} Q{x},{y} {x-r},{y} Q{x},{y} {x},{y-r}Z', YELLOW, YELLOW, 2)

TAIL = 'M176,128 L236,104 Q216,128 196,136 Q220,142 238,166 Q204,164 172,152Z'
BEAK = 'M67,111 L34,122 L66,133 Q72,122 67,111Z'
WING_SHAPE = 'M132,120 Q176,108 204,140 Q176,164 146,154 Q128,144 132,120Z'

def eye(mood):
    x, y, r = 100, 115, 13.5
    if mood == 'done': return [path(f'M{x-r},{y+r*.4} Q{x},{y-r*1.1} {x+r},{y+r*.4}', None, '#FFFFFF', r*.5)]
    if mood == 'paused': return [path(f'M{x-r},{y-r*.1} Q{x},{y+r*.95} {x+r},{y-r*.1}', None, '#FFFFFF', r*.45)]
    if mood == 'pressing': return [path(f'M{x-r},{y-r*.5} L{x+r*.5},{y} L{x-r},{y+r*.5}', None, '#FFFFFF', r*.45)]
    lx, ly = (r*.15, -r*.35) if mood == 'thinking' else (0, 0)
    if mood in ('listening', 'asking'): r *= 1.12
    return [oval(101, 115, 17.5, 17.5, '#FFFFFF'), oval(x, y, r, r, '#101A33'),
            oval(x-r*.3+lx, y-r*.35+ly*.6, r*.36, r*.36, '#FFFFFF'), oval(x+r*.35, y+r*.35, r*.17, r*.17, '#FFFFFF')]

def bird(mood):
    return ('group', 24, 125, 135, [
        path(TAIL, NAVY, NAVY, 6), oval(125, 135, 66, 60, NAVY),
        path('M66,143 Q74,196 128,195 Q172,192 186,158 Q150,170 122,150 Q92,130 66,143Z', CREAM),
        path('M62,122 Q58,150 74,160 Q98,166 104,148 Q104,132 84,128 Q72,126 62,122Z', RUST),
        path('M66,108 Q80,82 104,78 Q100,100 78,112Z', RUST), path(BEAK, YELLOW, YELLOW, 4), *eye(mood),
        oval(112, 143, 11, 7, PINK),
        ('group', WING[mood], 138, 128, [path(WING_SHAPE, BLUE, NAVY, 5), path('M158,136 Q174,134 186,141', None, LIGHT, 5)])])

def marks(mood, flipped=False):
    tx, ty, x, y = 37, 83, 150, 62
    if mood == 'listening':
        return [path(f'M{x+r*.5:g},{y-r*.87:g} A{r},{r} 0 0,1 {x+r:g},{y+r*.1:g}', None, BLUE, 7, 1-.22*i) for i, r in enumerate((16, 28, 40))]
    if mood == 'thinking':
        return [oval(x+i*24, y-8-i*9, r, r, BLUE, .55+.22*i) for i, r in enumerate((6, 8.5, 11))]
    if mood == 'pressing':
        turn = [(math.cos(math.radians(a)), math.sin(math.radians(a))) for a in (150, 195, 240, 285)]
        return [path(f'M{tx+c*14:.2f},{ty+s*14:.2f} L{tx+c*29:.2f},{ty+s*29:.2f}', None, RUST, 7) for c, s in turn]
    if mood == 'paused': return [path(f'M{x+dx},{y-16} l0,32', None, BLUE, 13) for dx in (14, 38)]
    if mood == 'done': return [star(x+26, y-8, 19), star(x+52, y+24, 11), star(x-4, y-26, 9)]
    if mood == 'asking':
        d = f'M{x+8},{y-14} q2,-20 21,-19 q20,2 17,20 q-2,12 -17,17 l0,9'
        if flipped: d = f'M{2*(x+28)-x-8},{y-14} q-2,-20 -21,-19 q-20,2 -17,20 q2,12 17,17 l0,9'
        return [path(d, None, RUST, 10), oval(x+(27 if flipped else 29), y+31, 6.5, 6.5, RUST)]
    return []

# The cap of learning mode. It lies over any of the pictures, so it stays clear of their marks.
def cap():
    return ('group', 16, 116, 66, [
        path('M97,72 L97,83 Q116,95 136,81 L136,70Z', NAVY, NAVY, 4),
        path('M116,46 L156,62 L118,79 L76,65Z', YELLOW, NAVY, 5),
        path('M116,62 Q92,65 87,71 L86,84', None, RUST, 5), oval(86, 87, 4.5, 5, RUST)])

# Measuring
def turned(shape, angle, x, y): return shapely.affinity.rotate(shape, angle, origin=(x, y))
def area(item):
    if item[0] == 'group': return turned(shapely.union_all([area(i) for i in item[4]]), item[1], item[2], item[3])
    d, fill, stroke, width, _ = item
    curve = parse_path(d)
    points = [(p.real, p.imag) for s in curve for p in (s.point(t/24) for t in range(25))]
    shape = Polygon(points).buffer(0) if fill else shapely.LineString(points)
    return shape.buffer(width/2) if stroke else shape

# Writing
def xml(items, pad, edge=None):
    out = ''
    for i in items:
        if i[0] == 'group':
            out += f'{pad}<group android:rotation="{i[1]:g}" android:pivotX="{i[2]:g}" android:pivotY="{i[3]:g}">\n{xml(i[4], pad+"    ", edge)}{pad}</group>\n'
            continue
        d, fill, stroke, width, alpha = i
        if edge: fill, stroke, width, alpha = fill and '#FFFFFF', '#FFFFFF', width + 2*OUTLINE, 1
        at = [f'android:pathData="{d}"']
        if fill: at.append(f'android:fillColor="{fill}"' + (f' android:fillAlpha="{alpha:g}"' if alpha < 1 else ''))
        if stroke: at.append(f'android:strokeColor="{stroke}" android:strokeWidth="{width:g}" android:strokeLineCap="round" android:strokeLineJoin="round"'
                             + (f' android:strokeAlpha="{alpha:g}"' if alpha < 1 else ''))
        out += f'{pad}<path ' + ('\n'+pad+'    ').join(at) + '/>\n'
    return out

NOTE = '<!-- 동글 제비. Drawn for this app. Made by design/make.py; change the drawing there. -->\n'
def vector(name, dp, view, body, note='', gradient=False):
    ns = ' xmlns:aapt="http://schemas.android.com/aapt"' if gradient else ''
    open(OUT+name+'.xml', 'w').write(f'{NOTE}{note}<vector xmlns:android="http://schemas.android.com/apk/res/android"{ns}\n'
        f'    android:width="{dp}dp" android:height="{dp}dp" android:viewportWidth="{view:g}" android:viewportHeight="{view:g}">\n{body}</vector>\n')

def placed(items, scale, x, y, outline=True):
    """Draw items with the drawing's point (0, 0) at (x, y)."""
    inner = (xml(items, '        ', True) if outline else '') + xml(items, '        ')
    return f'    <group android:scaleX="{scale:g}" android:scaleY="{scale:g}" android:translateX="{x:.3f}" android:translateY="{y:.3f}">\n{inner}    </group>\n'

def sky(shape, bottom):
    return (f'    <path android:pathData="{shape}">\n        <aapt:attr name="android:fillColor">\n'
            f'            <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="0" android:endY="{bottom}"\n'
            f'                android:startColor="{SKY_TOP}" android:endColor="{SKY}"/>\n        </aapt:attr>\n    </path>\n')

if __name__ == '__main__':
    beak = area(('group', 24, 125, 135, [path(BEAK, YELLOW, YELLOW, 4)]))
    tip = min(shapely.get_coordinates(beak).tolist(), key=lambda p: p[0])
    # The pointer: a 56 dp box with the tip of the beak at (TIP_X, TIP_Y). SkydivePointer uses the same numbers.
    TIP_X, TIP_Y, UNIT = 11, 19, .215
    dx, dy = TIP_X - tip[0]*UNIT, TIP_Y - tip[1]*UNIT
    for mood in WING:
        for flipped in ((False, True) if mood == 'asking' else (False,)):
            items = [bird(mood)] + marks(mood, flipped)
            x0, y0, x1, y1 = shapely.union_all([area(i) for i in items]).buffer(OUTLINE).bounds
            box = [x0*UNIT+dx, y0*UNIT+dy, x1*UNIT+dx, y1*UNIT+dy]
            print(f'{mood:10}', [round(v, 1) for v in box])
            assert min(box) >= 0 and max(box) <= 56, mood
            vector('swallow_'+mood+('_flipped' if flipped else ''), 56, 56, placed(items, UNIT, dx, dy),
                   f'<!-- The tip of the beak, the point being pressed, is at ({TIP_X}, {TIP_Y}). -->\n')
    x0, y0, x1, y1 = area(cap()).buffer(OUTLINE).bounds
    box = [x0*UNIT+dx, y0*UNIT+dy, x1*UNIT+dx, y1*UNIT+dy]
    print('cap       ', [round(v, 1) for v in box])
    assert min(box) >= 0 and max(box) <= 56, 'cap'
    vector('swallow_cap', 56, 56, placed([cap()], UNIT, dx, dy))
    still = [bird('idle')]
    x0, y0, x1, y1 = area(still[0]).buffer(OUTLINE).bounds
    cx, cy, wide = (x0+x1)/2, (y0+y1)/2, x1-x0
    def fit(name, dp, share, before='', gradient=False):
        s = dp*share/wide
        vector(name, dp, dp, before + placed(still, s, dp/2-cx*s, dp/2-cy*s), gradient=gradient)
    fit('swallow_bird', 64, 1)
    fit('ic_swallow', 108, .46)
    fit('widget_swallow', 64, .74, sky('M32,1a31,31 0,1 1,0 62a31,31 0,1 1,0 -62Z', 64), True)
    vector('ic_launcher_background', 108, 108, sky('M0,0h108v108h-108Z', 108), gradient=True)
    # One colour: the outline of the bird with its eye, wing and beak cut free.
    inside = lambda *i: area(('group', 24, 125, 135, list(i)))
    gap = 5
    wing = inside(('group', 12, 138, 128, [path(WING_SHAPE, BLUE)]))
    bill = inside(path(BEAK, YELLOW, YELLOW, 4))
    shape = area(still[0]).difference(bill.buffer(gap)).difference(wing.buffer(gap)).difference(inside(oval(101, 115, 17, 17, NAVY)))
    shape = shapely.union_all([shape, bill, wing.buffer(-2), inside(oval(101, 115, 6.5, 6.5, NAVY))]).simplify(.25)
    parts = [p for p in shapely.get_parts(shape) if p.area > 30]
    def flat(name, dp, share):
        s = dp*share/wide
        ring = lambda r: 'M' + 'L'.join(f'{(x-cx)*s+dp/2:.2f},{(y-cy)*s+dp/2:.2f}' for x, y in list(r.coords)[:-1]) + 'Z'
        d = ''.join(ring(p.exterior) + ''.join(ring(h) for h in p.interiors) for p in parts)
        vector(name, dp, dp, f'    <path android:fillColor="#FFFFFF" android:fillType="evenOdd"\n        android:pathData="{d}"/>\n')
    flat('ic_swallow_mono', 108, .46)
    flat('notification_swallow', 24, .96)
