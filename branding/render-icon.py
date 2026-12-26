# /// script
# requires-python = "==3.13.*"
# dependencies = ["bpy==5.3.1", "pillow>=11"]
# ///
"""Butler's launcher icon: the icon wears a butler's jacket, with a wing collar and a bow tie of atlas, the ikat silk of
Uzbekistan.

    uv run branding/render-icon.py

It writes the adaptive icon's layers, app/src/main/res/mipmap-<density>/ic_launcher_{background,foreground,monochrome}.png,
and branding/icon.png, the icon as a phone shows it. It touches nothing else.

The jacket is a small 3D scene, modeled on Android's 108-unit icon canvas (x to the right, y down, z out of the screen; a
launcher shows the middle 72 units) and rendered with Blender's Python package, which uv downloads on the first run (340 MB).
It renders on an NVIDIA card in about a minute, or on the CPU in some more. The one-color layer, for Android's themed icons,
is icon-monochrome.svg, drawn by a local Edge or Chrome (set BROWSER to use another Chromium browser).

Kept out of the design on purpose: a black bow on white (a mourning ribbon in Korea), a blue jacket with a red bow (a famous
cartoon detective), and red and white rays (the Rising Sun flag).
"""
import math
import os
import subprocess
import tempfile
from pathlib import Path

import bpy  # first: it brings bmesh and mathutils with it
import bmesh
import numpy as np
from mathutils import Vector
from PIL import Image

BRANDING = Path(__file__).resolve().parent
RES = BRANDING.parent / "app" / "src" / "main" / "res"
DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
MASTER = 1296  # a whole multiple of every size above, so each layer is rendered once and scaled down

# The silk: its knot and folds, the cloth, the broad zigzag, and the cloth where it shines.
DEEP, CLOTH, BAND, SHINE = "#08716E", "#0FA79B", "#FFE3A3", "#16BDB0"


# ---------------------------------------------------------------------------------------------------------- the studio

def rgb(color):
    """A hex color as Blender's linear values."""
    channels = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    return [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in channels] + [1.0]


def smooth(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3 - 2 * t)


def link(obj):
    bpy.context.scene.collection.objects.link(obj)
    return obj


def studio():
    """An empty scene seen straight from above, lit by soft boxes: a warm key from the top left, and cooler fills."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    cycles = bpy.context.preferences.addons["cycles"].preferences
    try:
        cycles.compute_device_type = "OPTIX"
        cycles.get_devices()
        for device in cycles.devices:
            device.use = device.type == "OPTIX"
        nvidia = any(device.use for device in cycles.devices)
    except TypeError:  # this build of Blender knows no OptiX, as on a Mac
        nvidia = False
    scene.cycles.device = "GPU" if nvidia else "CPU"
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "None"
    scene.view_settings.exposure = 0.26
    scene.world = bpy.data.worlds.new("world")
    scene.world.use_nodes = True
    sky = scene.world.node_tree.nodes["Background"]
    sky.inputs[0].default_value = rgb("#C9D2EE")
    sky.inputs[1].default_value = 0.30
    camera = bpy.data.cameras.new("camera")
    camera.type = "ORTHO"
    camera.ortho_scale = 108
    camera.clip_end = 1000
    scene.camera = link(bpy.data.objects.new("camera", camera))
    scene.camera.location = (54, -54, 300)
    softbox(2, -30, 120, 70, 186000, "#FFF3E2")
    softbox(125, 60, 70, 60, 24000, "#C6D4FF")
    softbox(54, 150, 40, 90, 15000, "#FFE0CF", deep=20)
    softbox(54, 120, 160, 120, 20000, "#FFF6EA", aim=(54, 60, 0))
    softbox(118, 14, 34, 14, 12000, "#E4EBFF", aim=(66, 58, 2), deep=80)  # a rim light along the lapels


def softbox(x, y, z, size, power, color, aim=(54, 54, 0), deep=None):
    light = bpy.data.lights.new("softbox", "AREA")
    light.energy, light.color = power, rgb(color)[:3]
    light.shape, light.size, light.size_y = "RECTANGLE", size, deep or size
    obj = link(bpy.data.objects.new("softbox", light))
    obj.location = (x, -y, z)
    obj.rotation_euler = (Vector((aim[0], -aim[1], aim[2])) - obj.location).to_track_quat("-Z", "Y").to_euler()


def material(name, color, rough, sheen=0.0, coat=0.0, spec=0.35, aniso=0.0, grain=0.0):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nodes, links = m.node_tree.nodes, m.node_tree.links
    surface = nodes["Principled BSDF"].inputs
    for key, value in {
        "Base Color": rgb(color), "Roughness": rough, "Specular IOR Level": spec, "Coat Weight": coat,
        "Coat Roughness": 0.12, "Sheen Weight": sheen, "Sheen Roughness": 0.4, "Anisotropic": aniso,
    }.items():
        surface[key].default_value = value
    if grain:
        where, noise, bump = (nodes.new(f"ShaderNode{kind}") for kind in ("TexCoord", "TexNoise", "Bump"))
        noise.inputs["Scale"].default_value = 1.4
        noise.inputs["Detail"].default_value = 6
        noise.inputs["Roughness"].default_value = 0.65
        bump.inputs["Strength"].default_value = grain
        bump.inputs["Distance"].default_value = 0.12
        links.new(where.outputs["Object"], noise.inputs["Vector"])
        links.new(noise.outputs["Fac"], bump.inputs["Height"])
        links.new(bump.outputs["Normal"], surface["Normal"])
    return m


def ground(light, middle, dark):
    """The icon's background: the jacket's cloth, from light at the top left to dark at the bottom right."""
    m = material("ground", light, rough=0.95, spec=0.25)
    nodes, links = m.node_tree.nodes, m.node_tree.links
    where, split = nodes.new("ShaderNodeNewGeometry"), nodes.new("ShaderNodeSeparateXYZ")
    links.new(where.outputs["Position"], split.inputs[0])
    across, down, both = (nodes.new("ShaderNodeMath") for _ in range(3))
    across.operation, down.operation, both.operation = "MULTIPLY", "MULTIPLY", "ADD"
    across.inputs[1].default_value, down.inputs[1].default_value = 0.35 / 145.8, -1.0 / 145.8
    links.new(split.outputs["X"], across.inputs[0])
    links.new(split.outputs["Y"], down.inputs[0])
    links.new(across.outputs[0], both.inputs[0])
    links.new(down.outputs[0], both.inputs[1])
    ramp = nodes.new("ShaderNodeValToRGB")
    first, last = ramp.color_ramp.elements
    first.position, first.color = 0.12, rgb(light)
    last.position, last.color = 0.92, rgb(dark)
    ramp.color_ramp.elements.new(0.5).color = rgb(middle)
    links.new(both.outputs[0], ramp.inputs[0])
    links.new(ramp.outputs[0], nodes["Principled BSDF"].inputs["Base Color"])
    mesh = bpy.data.meshes.new("ground")
    mesh.from_pydata([(-200, -300, 0), (300, -300, 0), (300, 200, 0), (-200, 200, 0)], [], [(0, 1, 2, 3)])
    mesh.materials.append(m)
    return link(bpy.data.objects.new("ground", mesh))


# ------------------------------------------------------------------------------------------------------ cloth and card

def ikat(name, width, height, colors, field, wild, seed, thread):
    """A picture woven as ikat. field(X, Y) gives the index of the color at each point (0 to 1 both ways); every warp
    thread is then shifted a little along its length, which gives ikat its combed, feathered edges."""
    random = np.random.default_rng(seed)
    count = width // thread + 1
    drift = np.cumsum(random.normal(0, 1, count))
    drift -= np.convolve(drift, np.ones(25) / 25, "same")
    shift = (random.normal(0, 1, count) * 0.55 + drift / (drift.std() + 1e-6) * 0.75) * wild
    threads = np.arange(width) // thread
    x, y = np.meshgrid((np.arange(width) + 0.5) / width, (np.arange(height) + 0.5) / height)
    palette = np.array([[int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)] for c in colors], np.float32)
    cloth = palette[field(x, y + shift[threads][None, :])]
    cloth = np.clip(cloth * (1 + random.normal(0, 0.035, count)[threads][None, :, None]), 0, 1)
    pixels = np.ones((height, width, 4), np.float32)
    pixels[..., :3] = cloth
    image = bpy.data.images.new(name, width, height)
    image.pixels.foreach_set(pixels.ravel())
    image.pack()
    return image


def silk(name, image, rough, aniso):
    m = material(name, "#FFFFFF", rough=rough, sheen=0.3, spec=0.45, coat=0.05, aniso=aniso)
    texture = m.node_tree.nodes.new("ShaderNodeTexImage")
    texture.image, texture.extension = image, "EXTEND"
    m.node_tree.links.new(texture.outputs["Color"], m.node_tree.nodes["Principled BSDF"].inputs["Base Color"])
    return m


def rounded(points, steps=14):
    """[(x, y, radius)] as an outline with its corners rounded."""
    out = []
    for k, (x, y, radius) in enumerate(points):
        corner = Vector((x, y))
        before, after = Vector(points[k - 1][:2]), Vector(points[(k + 1) % len(points)][:2])
        if radius <= 0:
            out.append((x, y))
            continue
        back, on = (before - corner).normalized(), (after - corner).normalized()
        half = back.angle(on) / 2
        reach = min(radius / math.tan(half), (before - corner).length * 0.5, (after - corner).length * 0.5)
        r = reach * math.tan(half)
        center = corner + (back + on).normalized() * (r / math.sin(half))
        start, end = corner + back * reach, corner + on * reach
        angle = math.atan2(start.y - center.y, start.x - center.x)
        turn = (math.atan2(end.y - center.y, end.x - center.x) - angle + math.pi) % (2 * math.pi) - math.pi
        out += [
            (center.x + r * math.cos(angle + turn * i / steps), center.y + r * math.sin(angle + turn * i / steps))
            for i in range(steps + 1)
        ]
    return out


def card(points, m, z, thick, bevel):
    """A flat shape cut from thick card, lying from z up, with soft edges."""
    curve = bpy.data.curves.new("card", "CURVE")
    curve.dimensions, curve.fill_mode = "2D", "BOTH"
    outline = rounded(points)
    spline = curve.splines.new("POLY")
    spline.points.add(len(outline) - 1)
    spline.use_cyclic_u = True
    for point, (x, y) in zip(spline.points, outline):
        point.co = (x, -y, 0, 1)
    curve.offset, curve.extrude = -bevel, max(0.0, thick / 2 - bevel)
    curve.bevel_depth, curve.bevel_resolution = bevel, 6
    curve.materials.append(m)
    link(bpy.data.objects.new("card", curve)).location.z = z + thick / 2


def sheet(shape, along, across, m, thick):
    """A bent sheet: shape(u, v) -> (x, y, z), with u and v from 0 to 1. Its picture runs along v (across) and u (along)."""
    points = [shape(i / along, j / across) for i in range(along + 1) for j in range(across + 1)]
    row = across + 1
    faces = [
        (i * row + j, (i + 1) * row + j, (i + 1) * row + j + 1, i * row + j + 1)
        for i in range(along) for j in range(across)
    ]
    mesh = bpy.data.meshes.new("sheet")
    mesh.from_pydata([(x, -y, z) for x, y, z in points], [], faces)
    mesh.materials.append(m)
    work = bmesh.new()
    work.from_mesh(mesh)
    bmesh.ops.recalc_face_normals(work, faces=work.faces)
    work.to_mesh(mesh)
    work.free()
    if sum(face.normal.z for face in mesh.polygons) < 0:
        mesh.flip_normals()
    mesh.polygons.foreach_set("use_smooth", [True] * len(mesh.polygons))
    uv = mesh.uv_layers.new(name="uv")
    for loop in mesh.loops:
        i, j = divmod(loop.vertex_index, row)
        uv.data[loop.index].uv = (j / across, i / along)
    body = link(bpy.data.objects.new("sheet", mesh)).modifiers.new("thickness", "SOLIDIFY")
    body.thickness, body.offset = thick, -1


# ---------------------------------------------------------------------------------------------------------- the jacket

def zigzag(x, y):
    """Stripes across a wing of the bow, from the knot (y = 0) to its outer edge, with long combed teeth."""
    return np.digitize(y + 0.20 * (np.abs((x * 2) % 1 * 2 - 1) - 0.5), (0.24, 0.37, 0.57, 0.80))


def wing(side, y0, width, height, m, z, puff, folds, phase, turn):
    """One loop of the bow, from the knot outwards: creases run out of the knot and soften towards a full outer edge."""
    cos, sin, waist = math.cos(turn), math.sin(turn), 3.4

    def shape(u, v):
        s = v * 2 - 1
        half = waist + (height - waist) * smooth(u * 1.05) ** 0.92
        x = 1.6 + (width - 1.6) * u + 1.5 * (1 - s * s) * u ** 3 - 1.5 * abs(s) ** 6 * u ** 5
        y = s * half * (1 - 0.03 * smooth((u - 0.85) / 0.15)) + 0.35 * u * u
        body = math.sin(math.pi * min(1.0, u ** 0.70 * 0.72 + 0.07)) * (1 - 0.50 * abs(s) ** 3)
        crease = abs(math.sin(math.pi * (2.3 * s + phase))) ** 0.75 - 0.6  # round ridges, sharp valleys
        wave = 0.55 * math.sin(math.pi * (1.3 * s + phase * 2)) * u ** 2
        lift = z + puff * body + folds * crease * (1 - u) ** 0.75 * smooth(u * 5) + wave
        return 54 + side * x * cos - y * sin, y0 + y * cos + side * x * sin, lift

    sheet(shape, 100, 72, m, 0.55)


def jacket():
    """The whole icon, in the order it is worn: the cloth behind, the shirt, the collar, the lapels, and the bow tie."""
    back = ground("#474B5C", "#252833", "#111219")
    shirt = material("shirt", "#FFFCF4", rough=0.7, spec=0.2, grain=0.10)
    collar = material("collar", "#FFFFFF", rough=0.55, spec=0.3)
    lapel = material("lapel", "#2B2E3B", rough=0.30, sheen=0.3, spec=0.6, coat=0.06, aniso=0.4)
    card(
        [(35.6, 37, .5), (54, 41, .3), (72.4, 37, .5), (71.6, 43, .5), (56, 126, .2), (52, 126, .2), (36.4, 43, .5)],
        shirt, 0.1, 1.3, 0.3,
    )
    for side in (1, -1):
        a, b = Vector((54 - side * 15.0, 22.4)), Vector((54 - side * 0.5, 41.0))
        tip = Vector((54 - side * 19.6, 40.2))

        def point(u, v, a=a, b=b, tip=tip):  # the wing collar: a folded point
            fold = a.lerp(b, v)
            p = fold.lerp(tip, u)
            far = (p - fold).length
            return p.x, p.y, 1.5 + 1.1 * math.sin(min(1, far / 1.8) * math.pi / 2) + 0.12 * far

        sheet(point, 28, 28, collar, 0.7)
        opening = [(18.2 * (1 - i / 24) + 0.9 * i / 24, 30.0 + 94.0 * i / 24, 0) for i in range(25)]
        edge = opening + [
            (9.5, 126, 0), (19.5, 76, 18), (28.6, 49, 1.4), (25.8, 45, .9), (30.4, 38.4, 1.1),
        ]
        edge = [(54 + side * x, y, radius) for x, y, radius in edge]
        card(edge[::side], lapel, 0.85 if side == 1 else 0.5, 3.0, 0.9)  # right over left

    y0, width, height = 47.4, 28.0, 15.2

    def weave(name, seed, colors):
        return silk(name, ikat(name, 768, 1024, colors, zigzag, 0.024, seed, 14), rough=0.36, aniso=0.55)

    for i, side in enumerate((1, -1)):
        behind = weave(f"behind{i}", 11 + i, (DEEP, DEEP, CLOTH, CLOTH, CLOTH))
        wing(side, y0, width * 0.985, height * 1.03, behind, 3.6, 3.2, 0.8, 0.31, turn=0.062)  # seen at the edges
        front = weave(f"front{i}", 3 + 4 * i, (DEEP, CLOTH, BAND, SHINE, SHINE))
        wing(side, y0, width, height, front, 5.4, 5.0, 1.6, (0.12, 0.41)[i], turn=-0.02)
    stripe = ikat("knot", 256, 256, (DEEP, CLOTH), lambda x, y: (np.abs(x - 0.42) < 0.20).astype(int), 0.02, 5, 8)

    def knot(u, v):
        t, s = (u - 0.5) * math.pi * 1.06, v * 2 - 1
        w = 5.9 * (1 - 0.10 * (1 - s * s) - 0.05 * s)
        lift = (4.4 * math.cos(t) + 0.42 * math.cos(t * 4 + 0.5) * (1 - s * s)) * (1 - 0.2 * abs(s) ** 3)
        return 54 + w * math.sin(t), y0 + 7.6 * s * (1 - 0.05 * math.sin(t) ** 2), 9.2 + lift

    sheet(knot, 72, 48, silk("knot", stripe, rough=0.34, aniso=0.45), 0.6)
    return back


# -------------------------------------------------------------------------------------------------------- the pictures

def render(folder, name, transparent):
    scene, out = bpy.context.scene, Path(folder) / f"{name}.png"
    scene.render.resolution_x = scene.render.resolution_y = MASTER
    scene.render.resolution_percentage = 100
    scene.render.film_transparent = transparent
    scene.cycles.samples = 160
    scene.cycles.use_adaptive_sampling = True
    scene.cycles.adaptive_threshold = 0.01
    scene.cycles.use_denoising = True
    scene.cycles.denoiser = "OPENIMAGEDENOISE"
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA" if transparent else "RGB"
    scene.render.image_settings.color_depth = "8"
    scene.render.filepath = str(out)
    bpy.ops.render.render(write_still=True)
    return Image.open(out).copy()


def scene_layers(folder):
    """The background is the jacket's cloth alone, the foreground everything on it with its shadow."""
    studio()
    back = jacket()
    worn = [o for o in bpy.context.scene.objects if o.type in ("MESH", "CURVE") and o != back]
    for o in worn:
        o.hide_render = True
    background = render(folder, "background", transparent=False)
    for o in worn:
        o.hide_render = False
    back.is_shadow_catcher = True
    return background, render(folder, "foreground", transparent=True)


def monochrome(folder):
    """icon-monochrome.svg as a picture, drawn by a browser with a throwaway profile."""
    browsers = [
        os.environ.get("BROWSER"),
        "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
        "C:/Program Files/Google/Chrome/Application/chrome.exe",
    ]
    browser = next((b for b in browsers if b and Path(b).exists()), None)
    if browser is None:
        raise SystemExit("No Edge or Chrome found; set BROWSER to a Chromium browser.")
    page, out = Path(folder) / "monochrome.html", Path(folder) / "monochrome.png"
    svg = (BRANDING / "icon-monochrome.svg").as_uri()
    page.write_text(
        "<!doctype html><style>html,body{margin:0;background:transparent}img{display:block}</style>"
        f'<img src="{svg}" width="{MASTER}" height="{MASTER}">',
        encoding="utf-8",
    )
    subprocess.run(
        [
            browser, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=1",
            "--default-background-color=00000000", f"--user-data-dir={Path(folder) / 'browser'}",
            f"--window-size={MASTER},{MASTER}", f"--screenshot={out}", page.as_uri(),
        ],
        check=True, timeout=60, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    return Image.open(out).convert("RGBA")


def as_shown(background, foreground, size=512):
    """The part a launcher shows, in the rounded shape Samsung's phones give it."""
    icon = Image.alpha_composite(background.convert("RGBA"), foreground)
    edge = MASTER // 6
    icon = icon.crop((edge, edge, MASTER - edge, MASTER - edge)).resize((size, size), Image.Resampling.LANCZOS)
    fine = np.abs((np.arange(size * 4) + 0.5) / (size * 2) - 1) ** 4.6
    mask = Image.fromarray(((fine[None, :] + fine[:, None] <= 1) * 255).astype(np.uint8))
    icon.putalpha(mask.resize((size, size), Image.Resampling.BOX))
    return icon


def main():
    with tempfile.TemporaryDirectory(prefix="butler-icon-", ignore_cleanup_errors=True) as folder:
        background, foreground = scene_layers(folder)
        layers = {"background": background, "foreground": foreground, "monochrome": monochrome(folder)}
        for name, picture in layers.items():
            if picture.size != (MASTER, MASTER):
                raise SystemExit(f"The {name} layer came out {picture.size}, not {MASTER} px square.")
            for density, px in DENSITIES.items():
                out = RES / f"mipmap-{density}" / f"ic_launcher_{name}.png"
                out.parent.mkdir(parents=True, exist_ok=True)
                picture.resize((px, px), Image.Resampling.LANCZOS).save(out, optimize=True)
        as_shown(background, foreground).save(BRANDING / "icon.png", optimize=True)
    print(f"Wrote {len(layers) * len(DENSITIES)} layers to {RES} and {BRANDING / 'icon.png'}")


if __name__ == "__main__":
    main()
