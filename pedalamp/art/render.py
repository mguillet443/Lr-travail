"""Le matériel de l'application, modélisé et rendu avec Blender (Cycles).

    pip install bpy pillow ; python render.py <dossier res/drawable-nodpi> [noms…]

Tout est vu de dessus, à plat, lumière en haut à gauche ; le fond est transparent et garde l'ombre portée.
Unité : le centimètre. Aucun produit réel n'est copié.
"""
import math, os, random, sys, tempfile
import bpy, bmesh
import numpy as np
from PIL import Image

OUT = sys.argv[1]; ONLY = set(sys.argv[2:]); TMP = tempfile.mkdtemp()
SAMPLES = int(os.environ.get("SAMPLES", 96))

# ---- géométrie ----
def obj(name, verts, faces, mat, loc=(0, 0, 0), smooth=True, auto=None):
    me = bpy.data.meshes.new(name); me.from_pydata(verts, [], faces); me.update()
    bm = bmesh.new(); bm.from_mesh(me); bmesh.ops.recalc_face_normals(bm, faces=bm.faces); bm.to_mesh(me); bm.free()
    for p in me.polygons: p.use_smooth = smooth
    if smooth and auto is not None: me.set_sharp_from_angle(angle=math.radians(auto))
    o = bpy.data.objects.new(name, me); o.location = loc; bpy.context.collection.objects.link(o)
    me.materials.append(mat); return o

def outline(w, h, r, k=10):
    pts = []
    for cx, cy, a0 in ((w/2-r, h/2-r, 0), (-w/2+r, h/2-r, 90), (-w/2+r, -h/2+r, 180), (w/2-r, -h/2+r, 270)):
        for i in range(k + 1):
            a = math.radians(a0 + 90 * i / k); pts.append((cx + r*math.cos(a), cy + r*math.sin(a)))
    return pts

def loft(name, w, h, r, prof, mat, loc=(0, 0, 0), auto=40):
    """Rectangle arrondi extrudé ; prof = [(retrait, z)…] du bas vers le haut, fermé au sommet."""
    v, f, n = [], [], None
    for ins, z in prof:
        ring = outline(w - 2*ins, h - 2*ins, max(r - ins, .02)); n = len(ring); v += [(x, y, z) for x, y in ring]
    for j in range(len(prof) - 1):
        for i in range(n): f.append((j*n+i, j*n+(i+1) % n, (j+1)*n+(i+1) % n, (j+1)*n+i))
    f.append(tuple(range((len(prof)-1)*n, len(prof)*n)))
    return obj(name, v, f, mat, loc, auto=auto)

def lathe(name, prof, mat, loc=(0, 0, 0), n=96, ridge=None, auto=35):
    """Révolution ; prof = [(rayon, z)…]. ridge(j, angle) -> facteur de rayon, pour les moletages."""
    v, f = [], []
    for j, (r, z) in enumerate(prof):
        for i in range(n):
            a = 2*math.pi*i/n; q = r * (ridge(j, a) if ridge else 1); v.append((q*math.cos(a), q*math.sin(a), z))
    for j in range(len(prof) - 1):
        for i in range(n): f.append((j*n+i, j*n+(i+1) % n, (j+1)*n+(i+1) % n, (j+1)*n+i))
    f.append(tuple(range((len(prof)-1)*n, len(prof)*n)))
    return obj(name, v, f, mat, loc, auto=auto)

def arc(r0, z0, rad, up=True, k=6):
    """Arrondi d'arête pour lathe : de (r0, z0) vers l'intérieur et le haut."""
    return [(r0 - rad*(1-math.cos(math.radians(90*i/k))), z0 + rad*math.sin(math.radians(90*i/k))) for i in range(k+1)]

def edge(ins, z, rad, k=6):
    return [(ins + rad*(1-math.cos(math.radians(90*i/k))), z + rad*math.sin(math.radians(90*i/k))) for i in range(k+1)]

def tube(name, pts, r, mat):
    cu = bpy.data.curves.new(name, "CURVE"); cu.dimensions = "3D"; cu.bevel_depth = r; cu.bevel_resolution = 8
    s = cu.splines.new("POLY"); s.points.add(len(pts)-1)
    for p, q in zip(s.points, pts): p.co = (*q, 1)
    o = bpy.data.objects.new(name, cu); cu.materials.append(mat); bpy.context.collection.objects.link(o); return o

# ---- matières ----
def rgb(h):
    c = [int(h[i:i+2], 16)/255 for i in (1, 3, 5)]
    return tuple(x/12.92 if x <= .04045 else ((x+.055)/1.055)**2.4 for x in c) + (1,)

def mat(name, color, rough=.4, metal=0, coat=0, bump=None, emit=None, spec=.5):
    """bump = (échelle du bruit, force) ou une fonction(nodes, links) -> sortie hauteur, avec force."""
    m = bpy.data.materials.new(name); m.use_nodes = True; N, L = m.node_tree.nodes, m.node_tree.links
    b = N["Principled BSDF"]; I = b.inputs
    I["Base Color"].default_value = rgb(color); I["Roughness"].default_value = rough; I["Metallic"].default_value = metal
    I["Coat Weight"].default_value = coat; I["Coat Roughness"].default_value = .08; I["Specular IOR Level"].default_value = spec
    if emit: I["Emission Color"].default_value = rgb(emit[0]); I["Emission Strength"].default_value = emit[1]
    if bump:
        co = N.new("ShaderNodeTexCoord"); bn = N.new("ShaderNodeBump"); bn.inputs["Strength"].default_value = bump[1]; bn.inputs["Distance"].default_value = .02
        if callable(bump[0]): h = bump[0](N, L, co)
        else:
            t = N.new("ShaderNodeTexNoise"); t.inputs["Scale"].default_value = bump[0]; t.inputs["Detail"].default_value = 3
            L.new(co.outputs["Object"], t.inputs["Vector"]); h = t.outputs["Fac"] if "Fac" in t.outputs else t.outputs[0]
        L.new(h, bn.inputs["Height"]); L.new(bn.outputs["Normal"], I["Normal"])
        if len(bump) > 2: L.new(bn.outputs["Normal"], I["Coat Normal"])
    return m

def leather(N, L, co):
    t = N.new("ShaderNodeTexVoronoi"); t.feature = "SMOOTH_F1"; t.inputs["Scale"].default_value = 9
    L.new(co.outputs["Object"], t.inputs["Vector"]); return t.outputs["Distance"]

def brushed(N, L, co):
    mp = N.new("ShaderNodeMapping"); mp.inputs["Scale"].default_value = (.6, 60, 1); t = N.new("ShaderNodeTexNoise"); t.inputs["Scale"].default_value = 3; t.inputs["Detail"].default_value = 4
    L.new(co.outputs["Object"], mp.inputs["Vector"]); L.new(mp.outputs["Vector"], t.inputs["Vector"]); return t.outputs[0]

def cloth_mat(name, light, dark):
    """Toile de baffle : armure croisée, fils clairs et foncés."""
    m = mat(name, light, .85); N, L = m.node_tree.nodes, m.node_tree.links; b = N["Principled BSDF"]
    co = N.new("ShaderNodeTexCoord"); sep = N.new("ShaderNodeSeparateXYZ"); L.new(co.outputs["Object"], sep.inputs[0])
    def op(kind, a, bb=None):
        n = N.new("ShaderNodeMath"); n.operation = kind
        for i, x in enumerate((a, bb)):
            if x is None: continue
            if isinstance(x, (int, float)): n.inputs[i].default_value = x
            else: L.new(x, n.inputs[i])
        return n.outputs[0]
    sx = op("SINE", op("MULTIPLY", sep.outputs[0], 30)); sy = op("SINE", op("MULTIPLY", sep.outputs[1], 30))
    weave = op("MULTIPLY", sx, sy); f = op("ADD", op("MULTIPLY", weave, .5), .5)
    mix = N.new("ShaderNodeMix"); mix.data_type = "RGBA"; mix.inputs[6].default_value = rgb(dark); mix.inputs[7].default_value = rgb(light)
    L.new(f, mix.inputs[0]); L.new(mix.outputs[2], b.inputs["Base Color"])
    bn = N.new("ShaderNodeBump"); bn.inputs["Distance"].default_value = .03; bn.inputs["Strength"].default_value = .7
    L.new(op("ABSOLUTE", weave), bn.inputs["Height"]); L.new(bn.outputs["Normal"], b.inputs["Normal"]); return m

# ---- scène ----
def reset(w, h, ppc, catcher=True, power=1.0):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    s = bpy.context.scene; s.render.engine = "CYCLES"; s.cycles.device = "CPU"; s.cycles.samples = SAMPLES; s.cycles.use_denoising = True
    s.cycles.max_bounces = 6; s.render.film_transparent = True; s.view_settings.view_transform = "Standard"; s.view_settings.look = "None"
    s.render.resolution_x = round(w*ppc); s.render.resolution_y = round(h*ppc); s.render.resolution_percentage = 100
    s.render.image_settings.file_format = "PNG"; s.render.image_settings.color_mode = "RGBA"
    c = bpy.data.cameras.new("c"); c.type = "ORTHO"; c.ortho_scale = max(w, h); c.clip_end = 200
    o = bpy.data.objects.new("c", c); o.location = (0, 0, 60); bpy.context.collection.objects.link(o); s.camera = o
    # Studio : dôme sombre plus clair en haut à gauche, une grande boîte à lumière, un contre-jour étroit.
    wd = bpy.data.worlds.new("w"); s.world = wd; wd.use_nodes = True; N, L = wd.node_tree.nodes, wd.node_tree.links
    co = N.new("ShaderNodeTexCoord"); dot = N.new("ShaderNodeVectorMath"); dot.operation = "DOT_PRODUCT"; dot.inputs[1].default_value = (-.55, .65, .52)
    L.new(co.outputs["Generated"], dot.inputs[0]); rp = N.new("ShaderNodeValToRGB"); e = rp.color_ramp.elements
    e[0].position = .0; e[0].color = (.5, .5, .55, 1); e[1].position = 1; e[1].color = (1.5, 1.45, 1.35, 1)
    for p, v in ((.08, .02), (.3, .02), (.42, .3), (.56, .42), (.68, .12), (.8, .16), (.88, 1.5)): e.new(p).color = (v, v*.98, v*.95, 1)
    L.new(dot.outputs["Value"], rp.inputs[0]); L.new(rp.outputs[0], N["Background"].inputs[0]); N["Background"].inputs[1].default_value = .75
    def area(loc, size, sy, watts):
        l = bpy.data.lights.new("a", "AREA"); l.shape = "RECTANGLE"; l.size = size; l.size_y = sy; l.energy = watts * power
        o = bpy.data.objects.new("a", l); o.location = loc; bpy.context.collection.objects.link(o)
        from mathutils import Vector
        o.rotation_euler = (Vector((0, 0, 0)) - Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    area((-13, 17, 34), 15, 11, 12500); area((26, -8, 22), 3, 24, 1500)
    if catcher:
        p = obj("sol", [(-60, -60, 0), (60, -60, 0), (60, 60, 0), (-60, 60, 0)], [(0, 1, 2, 3)], mat("sol", "#808080", 1), smooth=False); p.is_shadow_catcher = True

def shoot(name, q=88):
    p = os.path.join(TMP, name + ".png"); bpy.context.scene.render.filepath = p; bpy.ops.render.render(write_still=True)
    im = Image.open(p).convert("RGBA"); a = np.asarray(im).astype(float)
    # L'ombre s'éteint avant le bord de l'image ; l'objet, opaque, n'est pas touché.
    h, w = a.shape[:2]; yy, xx = np.mgrid[:h, :w]; d = np.minimum(np.minimum(xx, w-1-xx), np.minimum(yy, h-1-yy)) / max(8, .13*min(w, h))
    soft = np.clip(d, 0, 1)**1.5; k = np.clip((a[..., 3]/255 - .9)/.1, 0, 1); a[..., 3] = np.clip(a[..., 3] - 22, 0, 255)/233*255 * soft*(1-k) + a[..., 3]*k
    im = Image.fromarray(a.round().astype("uint8")); im.save(os.path.join(OUT, name + ".webp"), quality=q, alpha_quality=90, method=6); print("->", name, im.size, flush=True)

CHROME = lambda: mat("chrome", "#E8E6E2", .12, 1)
STEEL = lambda: mat("acier", "#B9B6B0", .3, 1)
BLACK = lambda: mat("noir", "#151413", .42, 0, .3)
JOBS = {}
def job(f): JOBS[f.__name__] = f; return f
def want(n): return not ONLY or n in ONLY

# ---- boîtiers (découpés en neuf par l'application) : 6 × 6 cm, marge 0,7 ----
PAINT = {"orange": "#F26A12", "blue": "#1F62D8", "green": "#12925A", "yellow": "#F0BE10", "bone": "#CFC2A2", "red": "#C81A10", "silver": "#C9C7C2", "black": "#141211"}
@job
def boxes():
    for n, c in PAINT.items():
        if not want("box_" + n) and not want("boxes"): continue
        reset(7.4, 7.4, 56)
        if n == "silver": m = mat(n, c, .33, 1, 0, (60, .12))
        elif n == "black": m = mat(n, c, .5, .1, .15)                     # laque mate, sans grain : le milieu est étiré
        else: m = mat(n, c, .38, .15, .9, (26, .05, True))
        loft("boite", 6, 6, .62, [(0, .02), (.04, .0+.06), (.2, 1.7)] + edge(.2, 1.7, .16), m)
        shoot("box_" + n)

@job
def knobs():
    for n, body, cap, metal in (("knob_black", "#141312", "#2A2826", 0), ("knob_cream", "#D9CDAE", "#E6DCC2", 0), ("knob_metal", "#171615", "#D8D5CF", 1)):
        if not want(n) and not want("knobs"): continue
        reset(3.0, 3.0, 84)
        # Jupe à 36 crans : l'image reste juste quelle que soit la position ; seul le repère tourne.
        r = lambda j, a: 1 + (.022*math.cos(36*a) if j < 9 else 0)
        lathe("jupe", [(1.12, 0), (1.12, .12), (1.04, .2), (1.0, .9)] + arc(1.0, .9, .1, k=4) + [(.88, 1.0)], mat("j", body, .38, 0, .5), n=720, ridge=r, auto=50)
        lathe("capot", [(.80, .95), (.80, 1.06)] + arc(.80, 1.06, .06) + [(.70, 1.115), (.35, 1.10)], mat("k", cap, .25 if metal else .33, metal, 0 if metal else .4), auto=50)
        shoot(n)

@job
def footswitches():
    for n, z in (("switch_up", .62), ("switch_down", .24)):
        if not want(n) and not want("footswitches"): continue
        reset(3.0, 3.0, 96)
        lathe("rondelle", [(1.22, 0), (1.22, .06)] + arc(1.22, .06, .05), BLACK())
        k = 1/math.cos(math.pi/6)
        lathe("ecrou", [(1.02*k, .1), (1.02*k, .34), (.98*k, .42), (.9*k, .44)], CHROME(), n=6, auto=20).rotation_euler = (0, 0, .3)
        lathe("filet", [(.74, .4), (.74, .52), (.68, .58), (.6, .58), (.58, .3)], STEEL())
        lathe("poussoir", [(.54, .3), (.54, .45+z)] + arc(.54, .45+z, .2, k=10) + [(.2, .66+z)], CHROME())
        shoot(n)

@job
def leds():
    for n, c, on in (("led_off", "#5A0D08", 0), ("led_red", "#FF2412", 1), ("led_green", "#35E03A", 1), ("led_amber", "#FFC400", 1)):
        if not want(n) and not want("leds"): continue
        reset(1.5, 1.5, 96)
        lathe("bague", [(.52, 0), (.52, .1)] + arc(.52, .1, .08) + [(.36, .18), (.34, .05)], CHROME())
        r = .33; m = mat("verre", c, .12, 0, .3, emit=(c, 1.5) if on else None)
        lathe("dome", [(r, .05)] + [(r*math.cos(math.radians(a)), .12 + r*math.sin(math.radians(a))) for a in range(0, 90, 6)], m)
        if on: lathe("coeur", [(.09, .5), (.06, .52)], mat("coeur", "#FFFFFF", emit=("#FFF1E0", 3)))
        shoot(n)

@job
def jacks():
    """Fiche coudée branchée sur le côté d'une pédale : l'écrou touche le boîtier, le câble part vers le bas."""
    for n, d in (("jack_right", 1), ("jack_left", -1)):
        if not want(n) and not want("jacks"): continue
        reset(2.4, 3.4, 110)
        z = .75
        def across(o, x): o.rotation_euler = (0, d*math.pi/2, 0); o.location = (d*x, .55, z)
        across(lathe("ecrou", [(.44, 0), (.44, .2), (.4, .24)], STEEL(), n=6, auto=20), -1.05)
        across(lathe("canon", [(.3, 0), (.3, .4), (.26, .44)], CHROME()), -.85)
        loft("corps", .86, 1.5, .3, [(.03, .28), (0, .34), (0, 1.12)] + edge(0, 1.12, .12), CHROME(), (d*.0, .4, 0))
        lathe("vis", [(.13, 1.2), (.13, 1.26), (.1, 1.28)], STEEL(), (0, .8, 0))
        tube("manchon", [(0, -.3, z), (0, -.95, z)], .25, BLACK())
        for i in range(4): tube("bague%d" % i, [(0, -.5-.12*i, z), (0, -.55-.12*i, z)], .28, BLACK())
        tube("cable", [(0, -.9, z), (0, -2.2, z)], .17, mat("cable", "#1A1918", .5))
        shoot(n)

@job
def treadle():
    if not want("treadle"): return
    W, H = 7.4, 33.0; reset(W + .8, H + .8, 36)
    loft("chassis", W, H, .7, [(0, .02), (.1, 1.2)] + edge(.1, 1.2, .15), mat("ch", "#22201E", .45, .3, .3, (16, .35)))
    loft("plateau", W-1.5, H-1.4, .6, [(0, 1.3), (0, 2.6)] + edge(0, 2.6, .12), mat("alu", "#A9A6A0", .3, 1))
    rub = mat("gomme", "#191817", .62, 0, 0, (40, .15))
    loft("tapis", W-2.1, H-2.0, .45, [(0, 2.6), (0, 2.85)] + edge(0, 2.85, .08), rub)
    y = -H/2 + 2.0
    while y < H/2 - 1.9:
        loft("strie", W-3.0, .42, .2, [(0, 2.9), (0, 3.12)] + edge(0, 3.12, .1), rub, (0, y, 0)); y += .86
    for sx in (-1, 1):
        for sy in (-1, 1): lathe("vis", [(.2, 1.3), (.2, 1.42), (.14, 1.5)], CHROME(), (sx*(W/2-.4), sy*(H/2-.5), 0))
    shoot("treadle")

@job
def rail():
    if not want("rail"): return
    reset(60, 3.6, 36)
    loft("rail", 80, 3.1, .2, [(0, .02), (0, .7)] + edge(0, .7, .1), mat("r", "#56534E", .42, .6, 0, (brushed, .25)))
    loft("velcro", 80, 1.9, .1, [(0, .8), (0, .92), (.05, .96)], mat("v", "#0E0D0D", 1, 0, 0, (30, 1.0), spec=.1))
    shoot("rail", 80)

@job
def faceplate():
    for n, c in (("plate_gold", "#A17C34"),):
        if not want(n) and not want("faceplate"): continue
        reset(12.6, 6.6, 56)
        loft("plaque", 12, 6, .22, [(0, .02), (0, .12)] + edge(0, .12, .05), mat("p", c, .42, 1, 0, (brushed, .09)))
        shoot(n)

@job
def bezel():
    if not want("bezel"): return
    reset(7.4, 7.4, 56)
    m = mat("b", "#2A2725", .38, .7, .2, (18, .2))
    # Cadre creux, vitre au fond.
    o = [(0, .02), (0, .5)] + edge(0, .5, .12) + [(.36, .62), (.44, .55), (.46, .12)]
    loft("cadre", 6.7, 6.7, .4, o, m); loft("vitre", 5.86, 5.86, .12, [(0, .1), (0, .2)], mat("v", "#040303", .3, 0, 0, spec=.05))
    shoot("bezel")

# ---- amplis, vus de face ----
def cabinet(w, h, cloth, t=.62, corner=1.5):
    tol = mat("tolex", "#141210", .5, 0, .15, (leather, .9)); z = 1.6
    loft("caisse", w, h, .5, [(0, .02), (0, z)] + edge(0, z, .3), tol)
    # Ouverture : cadre en relief autour d'une toile en retrait, passepoil doré entre les deux.
    loft("passepoil", w-2*t, h-2*t, .25, [(0, z), (0, z+.36)] + edge(0, z+.36, .1), mat("or", "#C79A3E", .3, 1))
    loft("fond", w-2*t-.34, h-2*t-.34, .16, [(0, z+.3), (0, z+.465)], cloth)
    for sx in (-1, 1):
        for sy in (-1, 1):
            k = corner
            loft("coin", k, k, .5, [(-.02, .4), (-.02, z+.02)] + edge(-.02, z+.02, .3), CHROME(), (sx*(w/2-k/2+.01), sy*(h/2-k/2+.01), .03))
            loft("creux", k*.86, k*.86, .3, [(0, z), (0, z+.37), (.05, z+.40)], tol, (sx*(w/2-k*.84), sy*(h/2-k*.84), 0))
            lathe("rivet", [(.11, z+.3), (.11, z+.38), (.05, z+.42)], STEEL(), (sx*(w/2-.3), sy*(h/2-.3), 0))
    return z + .465

@job
def amp():
    """Grande façade, recadrée par l'application autour des réglages."""
    if not want("amp"): return
    reset(41, 25, 40); cabinet(40, 24, cloth_mat("toile", "#8F8A7E", "#1C1A18"), 1.0, 2.6); shoot("amp", 80)

@job
def tiles():
    if want("tile_amp") or want("tiles"):
        reset(13.4, 11.4, 40); z = cabinet(12.8, 10.8, cloth_mat("toile", "#8F8A7E", "#1C1A18"), .55, 1.5)
        loft("facade", 11.3, 2.1, .1, [(0, z-.1), (0, z+.1)] + edge(0, z+.1, .05), mat("p", "#C9A24E", .34, 1, 0, (brushed, .2)), (0, 3.62, 0))
        for i in range(7):
            x = -3.9 + i*1.22; lathe("b%d" % i, [(.44, z+.1), (.40, z+.55)] + arc(.40, z+.55, .06), BLACK(), (x, 3.62, 0))
            loft("t%d" % i, .09, .36, .03, [(0, z+.6), (0, z+.64)], mat("t", "#FFFFFF", .5), (x, 3.80, 0))
        lathe("voyant", [(.2, z+.1), (.18, z+.3), (.08, z+.36)], mat("vo", "#FF2412", emit=("#FF2412", 3)), (4.9, 3.62, 0))
        shoot("tile_amp")
    if want("tile_cab") or want("tiles"):
        reset(11.4, 11.4, 40); z = cabinet(10.8, 10.8, cloth_mat("toile", "#5E5A53", "#121110"), .55, 1.5)
        # Quatre haut-parleurs que l'on devine sous la toile.
        for sx in (-1, 1):
            for sy in (-1, 1):
                m = cloth_mat("hp", "#4C4841", "#0E0D0C"); o = lathe("hp", [(2.0, z), (1.98, z+.012), (1.6, z+.03), (.6, z+.012), (.55, z+.05), (.1, z+.09)], m, (sx*2.25, sy*2.25, 0)); 
        shoot("tile_cab")

for f in JOBS.values(): f()
