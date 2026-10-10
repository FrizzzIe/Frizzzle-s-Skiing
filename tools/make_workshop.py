"""Build the workshop's native Minecraft models, pixel icons, recipes, and translations."""
import json
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1] / "common/src/main/resources"
ASSETS = ROOT / "assets/ski"


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def box(start, end, texture, faces=None):
    return {"from": start, "to": end, "faces": {side: {"texture": "#" + texture} for side in (faces or ["north", "south", "east", "west", "up", "down"])}}


def block(name, elements):
    write(ASSETS / f"models/block/{name}.json", {
        "textures": {"wood": "minecraft:block/stripped_spruce_log", "metal": "minecraft:block/iron_block", "top": "ski:block/worktop", "particle": "minecraft:block/spruce_planks"},
        "elements": elements,
        "display": {"gui": {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [.7, .7, .7]}}})
    write(ASSETS / f"models/item/{name}.json", {"parent": f"ski:block/{name}"})
    write(ASSETS / f"blockstates/{name}.json", {"variants": {f"facing={direction}": {"model": f"ski:block/{name}", "y": angle} for direction, angle in [("north", 0), ("east", 90), ("south", 180), ("west", 270)]}})
    write(ROOT / f"data/ski/loot_table/blocks/{name}.json", {"type": "minecraft:block", "pools": [{"rolls": 1, "entries": [{"type": "minecraft:item", "name": f"ski:{name}"}], "conditions": [{"condition": "minecraft:survives_explosion"}]}]})


def recipe(name, pattern, keys):
    write(ROOT / f"data/ski/recipe/{name}.json", {"type": "minecraft:crafting_shaped", "category": "equipment", "pattern": pattern, "key": keys, "result": {"id": f"ski:{name}", "count": 1}})


def main():
    top = Image.new("RGBA", (32, 32), "#466270")
    d = ImageDraw.Draw(top)
    for y in range(0, 32, 4):
        d.line((0, y, 31, y), fill="#314d5b")
    for x in range(0, 32, 8):
        d.line((x, 0, x, 31), fill="#587581")
    d.rectangle((2, 2, 29, 29), outline="#84bcb5")
    for x in [4, 9, 14, 19, 24]:
        d.line((x, 3, x, 5), fill="#bfdace")
    (ASSETS / "textures/block").mkdir(parents=True, exist_ok=True)
    top.save(ASSETS / "textures/block/worktop.png")
    legs = [box([x, 0, z], [x + 3, 10, z + 3], "wood") for x in [1, 12] for z in [1, 12]]
    block("workshop", legs + [box([0, 9, 0], [16, 11.5, 16], "top"), box([3, 3, 2], [13, 7, 14], "wood"), box([7, 4, 1.7], [9, 5, 2.2], "metal"), box([1, 11.5, 5], [3, 12.5, 7], "metal"), box([13, 11.5, 9], [15, 12.5, 11], "metal")])
    block("board_rack", [box([1, 0, 1], [15, 2, 15], "wood"), box([2, 2, 10], [4, 16, 12], "wood"), box([12, 2, 10], [14, 16, 12], "wood"), box([2, 12, 10], [14, 14, 12], "wood"), box([2, 3, 5], [5, 5, 11], "metal"), box([11, 3, 5], [14, 5, 11], "metal")])
    for name in ["spray_can", "paintbrush", "pigment", "design_template"]:
        image = Image.new("RGBA", (32, 32)); d = ImageDraw.Draw(image)
        if name == "spray_can":
            d.rectangle((10, 8, 23, 27), fill="#354b5c", outline="#152531", width=2)
            d.rectangle((12, 11, 21, 23), fill="#39bac1"); d.rectangle((11, 6, 22, 9), fill="#b9c8ca")
            d.rectangle((15, 3, 20, 6), fill="#728f9b"); d.rectangle((18, 3, 21, 4), fill="#eef5f3")
            d.line((13, 25, 20, 25), fill="#c1dddd"); d.line((13, 12, 13, 19), fill="#8be2db")
        elif name == "paintbrush":
            d.line((8, 27, 21, 13), fill="#1b2931", width=7); d.line((8, 27, 21, 13), fill="#b88a51", width=4)
            d.polygon([(17, 14), (23, 7), (27, 10), (22, 17)], fill="#b7c9ce")
            d.polygon([(22, 8), (25, 3), (29, 7), (27, 11)], fill="#31bcc6")
        elif name == "pigment":
            d.rectangle((7, 10, 25, 27), fill="#253844", outline="#92b7bd", width=2)
            d.rectangle((6, 7, 26, 11), fill="#bcccd0"); d.rectangle((11, 15, 21, 23), fill="#28bac6")
            d.line((13, 17, 18, 17), fill="#a6f0e1", width=2)
        else:
            d.rectangle((6, 3, 25, 29), fill="#d8e2d3", outline="#4d666b", width=2)
            d.rounded_rectangle((12, 7, 20, 24), radius=3, fill="#286170")
            d.line((13, 20, 18, 11), fill="#71d7cb", width=2); d.line((9, 26, 21, 26), fill="#718a88")
        image.save(ASSETS / f"textures/item/{name}.png")
        write(ASSETS / f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"ski:item/{name}"}})
    recipe("workshop", [" I ", "PPP", "S S"], {"I": {"item": "minecraft:iron_ingot"}, "P": {"tag": "minecraft:planks"}, "S": {"item": "minecraft:stick"}})
    recipe("board_rack", ["S S", "S S", "PPP"], {"P": {"tag": "minecraft:planks"}, "S": {"item": "minecraft:stick"}})
    recipe("spray_can", [" I ", "IPI", " G "], {"I": {"item": "minecraft:iron_ingot"}, "P": {"item": "ski:pigment"}, "G": {"item": "minecraft:glass_bottle"}})
    recipe("paintbrush", ["W", "S"], {"W": {"item": "minecraft:white_wool"}, "S": {"item": "minecraft:stick"}})
    write(ROOT / "data/ski/tags/item/dyes.json", {"values": ["minecraft:" + c + "_dye" for c in ["white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"]]})
    write(ROOT / "data/ski/recipe/pigment.json", {"type": "minecraft:crafting_shapeless", "category": "misc", "ingredients": [{"tag": "ski:dyes"}], "result": {"id": "ski:pigment", "count": 8}})
    # Use native translated strings throughout, including actionable error messages.
    zh = {
        "studio": "雪板工坊", "name": "作品名称", "save": "保存雪板", "template": "制作样板", "undo": "撤销", "redo": "重做", "radius": "笔幅：%s", "opacity": "浓度：%s", "layer_opacity": "图层：%s", "symmetry.0": "对称：关闭", "symmetry.1": "左右对称", "symmetry.2": "前后对称", "untape": "揭开胶带", "colors": "颜色", "layers": "图层", "decals": "图案", "color": "颜色", "hex": "HEX 自定义颜色", "second_color": "设次色", "swap_colors": "交换", "base_color": "底漆", "edge_color": "侧边", "binding_color": "固定器", "finish.matte": "哑光", "finish.gloss": "亮光", "finish.metallic": "金属", "finish.wood": "木纹", "copy_face": "复制另一面", "mirror_pair": "镜像复制", "flip_world": "翻转工作台上的板", "previous": "↑", "next": "↓", "layer_name": "图层名称", "add_layer": "新图层", "remove_layer": "删除层", "hide_layer": "隐藏", "show_layer": "显示", "lock": "锁定", "unlock": "解锁", "lettering": "文字", "move": "移动", "drawing": "绘画", "preset.alpine": "山地", "preset.race": "竞速", "preset.aurora": "极光", "face.0": "板面", "face.1": "板底", "side.0": "右板", "side.1": "左板", "canvas": "平面画布", "preview": "三维预览", "close": "返回世界", "cost": "保存需 %s 份颜料", "canvas_hint": "滚轮缩放 · 右键平移", "preview_hint": "拖动旋转 · 翻面查看", "ready": "按住绘画 · Ctrl 吸色 · Ctrl+S 保存", "loading": "正在读取雪板…", "unsaved": "有新修改 · 草稿自动保存在本机", "saved": "雪板已保存，可以拿去滑了", "template_saved": "设计已保存，样板已放入背包", "saving": "正在保存雪板…", "draft_restored": "已恢复上次的未保存草稿", "draft_error": "草稿写入失败，请点击保存雪板", "timeout": "保存未获确认，草稿仍在本机，请重试", "conflict": "雪板已有新版本，请重新打开；草稿已保留", "invalid": "设计数据无效，原雪板保持完好", "upload_error": "传输未完成，请重新保存", "capacity": "作品达到容量上限，请撤销或删减图层", "locked": "这个图层已锁定，请先解锁", "last_layer": "每个板面至少保留一个图层", "pigment": "颜料不足：用任意染料合成颜料", "paper": "制作样板需要一张纸", "second_set": "渐变次色已设置", "flipped": "工作台上的雪板已翻面", "insert": "手持雪板右键放上；空手右键打开工坊", "busy": "有人正在编辑这块雪板，请稍候", "empty_ink": "颜料用完了：副手拿染料，右键补充", "refilled": "已调色并补充颜料：%s", "ink": "颜料余量：%s", "tool_hint": "按住右键喷绘 · 潜行右键调色", "author": "作者：%s", "template_hint": "对工作台上的雪板右键复刻设计", "blank_template": "这张样板还没有图案"
    }
    en = {
        "studio": "Board Studio", "name": "Design name", "save": "Save board", "template": "Blueprint", "undo": "Undo", "redo": "Redo", "radius": "Size: %s", "opacity": "Flow: %s", "layer_opacity": "Layer: %s", "symmetry.0": "Symmetry: off", "symmetry.1": "Mirror width", "symmetry.2": "Mirror length", "untape": "Remove tape", "colors": "Color", "layers": "Layers", "decals": "Decals", "color": "Color", "hex": "Custom HEX color", "second_color": "Second", "swap_colors": "Swap", "base_color": "Base", "edge_color": "Edge", "binding_color": "Bindings", "finish.matte": "Matte", "finish.gloss": "Gloss", "finish.metallic": "Metal", "finish.wood": "Wood", "copy_face": "Copy face", "mirror_pair": "Mirror copy", "flip_world": "Flip board on bench", "previous": "↑", "next": "↓", "layer_name": "Layer name", "add_layer": "Add layer", "remove_layer": "Delete", "hide_layer": "Hide", "show_layer": "Show", "lock": "Lock", "unlock": "Unlock", "lettering": "Text", "move": "Move", "drawing": "Draw", "preset.alpine": "Alpine", "preset.race": "Race", "preset.aurora": "Aurora", "face.0": "Top", "face.1": "Base", "side.0": "Right ski", "side.1": "Left ski", "canvas": "Canvas", "preview": "3D preview", "close": "Back to world", "cost": "%s pigment to save", "canvas_hint": "Scroll to zoom · Right-drag to pan", "preview_hint": "Drag to rotate · Flip to inspect", "ready": "Hold to paint · Ctrl eyedropper · Ctrl+S save", "loading": "Loading board…", "unsaved": "Modified · Draft saved locally", "saved": "Board saved. Ready to ride!", "template_saved": "Saved. Blueprint added to inventory", "saving": "Saving board…", "draft_restored": "Recovered your unfinished draft", "draft_error": "Could not write draft. Please save the board", "timeout": "Save not confirmed. Draft retained; retry", "conflict": "Board changed. Reopen studio; draft retained", "invalid": "Invalid design. Original board preserved", "upload_error": "Incomplete upload. Please save again", "capacity": "Design is full. Undo or reduce layers", "locked": "Unlock this layer before painting", "last_layer": "Keep at least one layer per surface", "pigment": "Need pigment: craft it from any dye", "paper": "A blueprint requires one paper", "second_set": "Gradient's second color set", "flipped": "Board flipped on the workbench", "insert": "Use a board to insert; empty hand opens studio", "busy": "Another player is editing this board", "empty_ink": "Out of paint. Hold dye offhand and use to refill", "refilled": "Color mixed; paint remaining: %s", "ink": "Paint remaining: %s", "tool_hint": "Hold use to paint · Sneak-use to mix color", "author": "By %s", "template_hint": "Use on a workbench board to copy this design", "blank_template": "This blueprint has no design yet"
    }
    tools = [("pen", "像素笔", "Pixel pen"), ("brush", "画笔", "Brush"), ("spray", "喷罐", "Spray"), ("eraser", "橡皮", "Eraser"), ("fill", "填色", "Fill"), ("gradient", "渐变", "Gradient"), ("line", "直线", "Line"), ("rectangle", "色块", "Rectangle"), ("ellipse", "椭圆", "Ellipse"), ("stencil", "模板", "Stencil"), ("text", "文字", "Text"), ("tape", "胶带", "Tape")]
    stencils = [("lightning", "闪电", "Bolt"), ("mountain", "山峰", "Mountain"), ("snowflake", "雪花", "Snow"), ("star", "星星", "Star"), ("checker", "棋盘", "Check"), ("stripes", "条纹", "Stripe"), ("wave", "波浪", "Wave"), ("heart", "爱心", "Heart")]
    zh["bindings_hint"] = "显示或隐藏固定器遮挡，方便绘制其下方的图案。"
    en["bindings_hint"] = "Show or hide bindings while painting beneath them."
    zh.update({"rotate_left": "↶", "rotate_right": "↷", "reset_view": "复位",
               "canvas_hint": "滚轮缩放 · 右键平移 · R 旋转", "canvas_hint_short": "R 旋转"})
    en.update({"rotate_left": "↶", "rotate_right": "↷", "reset_view": "Fit",
               "canvas_hint": "Scroll zoom · Right-drag pan · R rotate", "canvas_hint_short": "R rotate"})
    for key, chinese, english in tools:
        zh["tool." + key] = chinese; en["tool." + key] = english
    for key, chinese, english in stencils:
        zh["stencil." + key] = chinese; en["stencil." + key] = english
    zh_hints = {"save": "把图层和图案写入这块雪板；生存模式消耗显示的颜料数量。", "template": "保存并用一张纸制作设计样板，可在其他雪板上复刻。", "undo": "Ctrl+Z 撤销整个笔画。", "redo": "Ctrl+Y 或 Ctrl+Shift+Z 重做。", "tool.spray": "柔边颗粒喷涂；停留越久，颜色越浓。", "tool.fill": "填充当前可见图案中的相连区域。", "tool.gradient": "拖出范围，从当前色过渡到次色。", "tool.tape": "拖出遮蔽区域，后续喷绘不会涂到这里。", "untape": "揭去当前图层的胶带，露出此前保留的图案。", "move": "点击选中图案并拖动；旋转、缩放按钮调整所选图案。", "copy_face": "把当前面的底色和图层复制到另一面。", "mirror_pair": "双板复制到另一块并镜像；单板镜像复制到另一面。", "finish.gloss": "亮光表面，实际反射取决于游戏光照与光影。", "flip_world": "翻转实物，方便在世界里喷涂板底。", "close": "返回世界，未保存的编辑保留为本机草稿。"}
    en_hints = {"save": "Write all layers to this board. Survival consumes the pigment shown below.", "template": "Save and make a reusable blueprint with one paper.", "undo": "Ctrl+Z: undo a whole stroke.", "redo": "Ctrl+Y or Ctrl+Shift+Z: redo.", "tool.spray": "Soft particle spray. Hold still to build up color.", "tool.fill": "Fill a connected region of the visible painting.", "tool.gradient": "Drag a gradient from the active color to the second color.", "tool.tape": "Drag an area to protect it from later paint.", "untape": "Peel this layer's tape to reveal the protected design.", "move": "Pick and drag a mark. Rotate and scale buttons adjust the selection.", "copy_face": "Copy this face's base and layers to the opposite face.", "mirror_pair": "Mirror-copy to the other ski, or the opposite snowboard face.", "flip_world": "Flip the physical board to paint its base in the world.", "close": "Return to the world, retaining unfinished edits in a local draft."}
    zh_hints["finish.gloss"] = "纹理带有柔和高光，表现亮光质感。"
    en_hints["finish.gloss"] = "Soft highlights in the texture give the finish a glossy appearance."
    zh_hints.update({"rotate_left": "逆时针旋转画布 90°，自动适配窗口。快捷键：Shift+R。",
                     "rotate_right": "顺时针旋转画布 90°，横过来画。快捷键：R。",
                     "reset_view": "恢复竖向画布，并重置缩放和平移。快捷键：Home。"})
    en_hints.update({"rotate_left": "Rotate canvas 90° counterclockwise and fit to the window. Shift+R.",
                     "rotate_right": "Rotate canvas 90° clockwise to paint horizontally. R.",
                     "reset_view": "Restore the upright canvas and reset zoom and pan. Home."})
    for language, strings, hints in [("zh_cn", zh, zh_hints), ("en_us", en, en_hints)]:
        path = ASSETS / f"lang/{language}.json"
        data = json.loads(path.read_text(encoding="utf-8"))
        for key, value in strings.items():
            data["workshop.ski." + key] = value
            data["workshop.ski." + key + ".hint"] = hints.get(key, value)
        labels = {"workshop": ("雪板工坊", "Board Workshop"), "board_rack": ("雪板展示架", "Board Rack"), "spray_can": ("喷漆罐", "Spray Can"), "paintbrush": ("雪板画笔", "Board Paintbrush"), "pigment": ("混合颜料", "Mixed Pigment"), "design_template": ("雪板设计样板", "Board Blueprint")}
        for key, values in labels.items():
            data["item.ski." + key] = values[0 if language == "zh_cn" else 1]
            if key in ["workshop", "board_rack"]:
                data["block.ski." + key] = values[0 if language == "zh_cn" else 1]
        data["screen.ski.workshop"] = "雪板工坊" if language == "zh_cn" else "Board Workshop"
        data["screen.ski.paint_tool"] = "调色与喷幅" if language == "zh_cn" else "Mix Color & Set Flow"
        data["tag.item.ski.dyes"] = "调色用染料" if language == "zh_cn" else "Paint mixing dyes"
        write(path, data)


if __name__ == "__main__":
    main()
