#!/usr/bin/env python3
"""
把 Waystones (Fabric) 的资源导出为 CraftEngine 资源包。

用法:
    python export_ce_waystones.py <waystones assets/waystones 目录> <输出 pack 目录>

需要 Pillow（用于烘焙共享石碑符文的染色贴图）。

导出范围:
  - 10 种普通传送石碑 (waystone)
  - 8 种同族/共享传送石碑 (sharestone)
  - 配方所需的 warp_stone 物品及其配方
  - 对应的合成配方（含苔石转换配方）

说明:
  - 原版模型是两格高（half=lower/upper）。CraftEngine 方块按单格定义，
    这里把 bottom(0..16) + top(上移 16) + 符文叠加层合并成一个 32 像素高的模型，
    由单格方块一次渲染；碰撞仍为 1 格。
  - 共享石碑原版通过 DyeColor 给符文染色，这里直接烘焙到每材质的符文贴图里。
  - 普通传送石碑原版符文颜色取自 WaystoneTypes 注册值：
    默认白色，blackstone/end_stone 使用各自颜色。
"""
from __future__ import annotations

import copy
import json
import shutil
import sys
from pathlib import Path

from PIL import Image

WAYSTONES = [
    "andesite_waystone",
    "mossy_andesite_waystone",
    "sandstone_waystone",
    "blackstone_waystone",
    "deepslate_waystone",
    "end_stone_waystone",
    "red_nether_bricks_waystone",
    "purpur_waystone",
    "prismarine_waystone",
    "mud_bricks_waystone",
]

# 名称 -> (原版 WaystoneTypes 中的符文颜色 int；-1 表示白色)
WAYSTONE_RUNE_COLOR = {
    "blackstone_waystone": -6737101,
    "end_stone_waystone": -9305857,
}
# 同族传送石碑（共享石碑）。颜色从源包 items/*_sharestone.json 的 tints 中读取。
SHARESTONES = [
    "copper_sharestone",
    "prismarine_sharestone",
    "gold_sharestone",
    "diamond_sharestone",
    "amethyst_sharestone",
    "lapis_sharestone",
    "emerald_sharestone",
    "redstone_sharestone",
]

# 共享石碑 family 键
SHARESTONE_FAMILY = {
    "copper_sharestone": "copper",
    "prismarine_sharestone": "prismarine",
    "gold_sharestone": "gold",
    "diamond_sharestone": "diamond",
    "amethyst_sharestone": "amethyst",
    "lapis_sharestone": "lapis",
    "emerald_sharestone": "emerald",
    "redstone_sharestone": "redstone",
}

# 导出配方（源文件名去掉 .json），按依赖顺序
RECIPES = [
    "warp_stone",
    "andesite_waystone",
    "mossy_andesite_waystone",
    "sandstone_waystone",
    "blackstone_waystone",
    "deepslate_waystone",
    "end_stone_waystone",
    "red_nether_bricks_waystone",
    "purpur_waystone",
    "prismarine_waystone",
    "mud_bricks_waystone",
    "mossy_waystone_from_moss_blocks",
    "mossy_waystone_from_vines",
    "copper_sharestone",
    "prismarine_sharestone",
    "gold_sharestone",
    "diamond_sharestone",
    "amethyst_sharestone",
    "lapis_sharestone",
    "emerald_sharestone",
    "redstone_sharestone",
]


def load_json(path: Path):
    with path.open("r", encoding="utf-8") as f:
        return json.load(f)


def dump_json(path: Path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write("\n")


def shift_elements(elements, dy: float):
    out = copy.deepcopy(elements)
    for el in out:
        for key in ("from", "to"):
            if key in el:
                el[key][1] = round(el[key][1] + dy, 4)
        rot = el.get("rotation")
        if isinstance(rot, dict) and "origin" in rot:
            rot["origin"][1] = round(rot["origin"][1] + dy, 4)
    return out


def clean_faces(elements, remove_cullface=True, remove_tintindex=True):
    out = copy.deepcopy(elements)
    for el in out:
        faces = el.get("faces")
        if not isinstance(faces, dict):
            continue
        for face in faces.values():
            if not isinstance(face, dict):
                continue
            if remove_cullface:
                face.pop("cullface", None)
            if remove_tintindex:
                face.pop("tintindex", None)
    return out


def argb_to_rgb(value: int):
    value &= 0xFFFFFFFF
    return ((value >> 16) & 0xFF, (value >> 8) & 0xFF, value & 0xFF)


def tint_image(src: Path, dst: Path, color_int: int):
    rgb = argb_to_rgb(color_int)
    dst.parent.mkdir(parents=True, exist_ok=True)
    with Image.open(src) as im:
        im = im.convert("RGBA")
        px = im.load()
        for y in range(im.height):
            for x in range(im.width):
                r, g, b, a = px[x, y]
                if a == 0:
                    continue
                px[x, y] = (r * rgb[0] // 255, g * rgb[1] // 255, b * rgb[2] // 255, a)
        im.save(dst)


def export_block_models(assets: Path, pack_rp: Path):
    models = pack_rp / "assets" / "waystones" / "models"
    textures = pack_rp / "assets" / "waystones" / "textures"
    (textures / "block").mkdir(parents=True, exist_ok=True)
    (models / "block").mkdir(parents=True, exist_ok=True)

    # --- 普通传送石碑：bottom + top(+16) + runes ---
    w_bottom = load_json(assets / "models/block/waystone_bottom.json")["elements"]
    w_top = shift_elements(load_json(assets / "models/block/waystone_top.json")["elements"], 16)
    w_runes = clean_faces(load_json(assets / "models/block/waystone_runes.json")["elements"])

    for variant in WAYSTONES:
        tex_src = assets / f"textures/block/{variant}.png"
        if not tex_src.exists():
            raise FileNotFoundError(tex_src)
        shutil.copy2(tex_src, textures / "block" / f"{variant}.png")

        rune_color = WAYSTONE_RUNE_COLOR.get(variant, -1)
        active_png = textures / "block" / f"waystone_runes_{variant}_active.png"
        tint_image(assets / "textures/block/waystone_runes.png", active_png, rune_color)

        # 未激活：完全不带符文（显示为一块纯石碑，没有任何字/印子）
        base_model = {
            "credit": "Exported from Waystones (Fabric); see licenses/Waystones-LICENSE.txt",
            "ambientocclusion": False,
            "textures": {
                "particle": f"waystones:block/{variant}",
                "texture": f"waystones:block/{variant}",
            },
            "elements": clean_faces(w_bottom) + clean_faces(w_top),
        }
        dump_json(models / "block" / f"{variant}.json", base_model)

        # 已激活：在石碑上叠加彩色符文
        active_model = copy.deepcopy(base_model)
        active_model["textures"]["runes"] = f"waystones:block/waystone_runes_{variant}_active"
        active_model["elements"] = clean_faces(w_bottom) + clean_faces(w_top) + w_runes
        dump_json(models / "block" / f"{variant}_active.json", active_model)

    # --- 同族/共享传送石碑：bottom + top(+16) + runes ---
    s_bottom = clean_faces(load_json(assets / "models/block/sharestone_bottom.json")["elements"])
    s_top = clean_faces(shift_elements(load_json(assets / "models/block/sharestone_top.json")["elements"], 16))
    s_runes = clean_faces(load_json(assets / "models/block/sharestone_runes.json")["elements"])

    # 基础共享石碑底座贴图（所有变体共用 andesite_waystone 贴图）
    shutil.copy2(assets / "textures/block/andesite_waystone.png", textures / "block" / "andesite_waystone.png")
    # 源符文贴图也保留一份（未染色）
    shutil.copy2(assets / "textures/block/sharestone_runes.png", textures / "block" / "sharestone_runes.png")

    for variant in SHARESTONES:
        item_json = load_json(assets / f"items/{variant}.json")
        tint_value = item_json["model"]["tints"][0]["value"]
        tint_png = textures / "block" / f"sharestone_runes_{variant}.png"
        tint_image(assets / "textures/block/sharestone_runes.png", tint_png, tint_value)

        model = {
            "credit": "Exported from Waystones (Fabric); see licenses/Waystones-LICENSE.txt",
            "ambientocclusion": False,
            "textures": {
                "3": f"waystones:block/sharestone_runes_{variant}",
                "particle": "minecraft:block/andesite",
                "texture": "waystones:block/andesite_waystone",
            },
            "elements": s_bottom + s_top + s_runes,
        }
        dump_json(models / "block" / f"{variant}.json", model)


def export_item_models(assets: Path, pack_rp: Path):
    models_item = pack_rp / "assets/waystones/models/item"
    textures = pack_rp / "assets/waystones/textures"
    models_item.mkdir(parents=True, exist_ok=True)
    (textures / "item").mkdir(parents=True, exist_ok=True)

    # 普通传送石碑物品模型：直接复制原版 item 模型（waystone 基础 + 各变体外层）
    shutil.copy2(assets / "models/item/waystone.json", models_item / "waystone.json")
    for variant in WAYSTONES:
        shutil.copy2(assets / f"models/item/{variant}.json", models_item / f"{variant}.json")

    # 共享石碑物品模型：复制完整 sharestone 模型，替换符文贴图为烘焙颜色版本，移除 tintindex
    sharestone_base = load_json(assets / "models/item/sharestone.json")
    for variant in SHARESTONES:
        m = copy.deepcopy(sharestone_base)
        m["textures"]["1"] = f"waystones:block/sharestone_runes_{variant}"
        m["elements"] = clean_faces(m["elements"], remove_cullface=True, remove_tintindex=True)
        dump_json(models_item / f"{variant}.json", m)

    # warp_stone 物品模型与贴图
    shutil.copy2(assets / "models/item/warp_stone.json", models_item / "warp_stone.json")
    shutil.copy2(assets / "textures/item/warp_stone.png", textures / "item" / "warp_stone.png")

    # 搜索图标（工具自带，不来自 Waystones 模组）
    search_icon = Path(__file__).with_name("search_icon.png")
    if search_icon.exists():
        shutil.copy2(search_icon, textures / "item" / "search_icon.png")
        dump_json(models_item / "search_icon.json", {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": "waystones:item/search_icon"},
        })


def export_lang(assets: Path, pack_rp: Path):
    lang_out = pack_rp / "assets/waystones/lang"
    lang_out.mkdir(parents=True, exist_ok=True)
    for src in (assets / "lang").glob("*.json"):
        data = load_json(src)
        if src.stem in ("zh_cn", "zh_tw"):
            data["item.waystones.search_icon"] = "搜索"
        else:
            data.setdefault("item.waystones.search_icon", "Search")
        dump_json(lang_out / src.name, data)


def yaml_quote(s: str) -> str:
    return '"' + s.replace('\\', '\\\\').replace('"', '\\"') + '"'


def export_item_config(pack: Path):
    lines = ["items:"]
    item_ids = WAYSTONES + SHARESTONES

    for item_id in item_ids:
        lang_key = f"block.waystones.{item_id}"
        lines.append(f"  waystones:{item_id}:")
        lines.append("    material: minecraft:paper")
        lines.append("    data:")
        lines.append(f"      item_name: <!i><lang:{lang_key}>")
        lines.append(f"    model: waystones:item/{item_id}")
        lines.append("    behavior:")
        lines.append("      type: block_item")
        lines.append("      block:")
        lines.append("        loot:")
        lines.append("          template: default:loot_table/self")
        lines.append("        settings:")
        lines.append("          hardness: 3.0")
        lines.append("          resistance: 6.0")
        lines.append("          push_reaction: block")
        lines.append("          can_occlude: false")
        lines.append("          is_suffocating: false")
        lines.append("          is_view_blocking: false")
        lines.append("          is_redstone_conductor: false")
        lines.append("          use_shape_for_light_occlusion: false")
        lines.append("          propagate_skylight: true")
        lines.append("          sounds:")
        lines.append("            break: minecraft:block.stone.break")
        lines.append("            place: minecraft:block.stone.place")
        lines.append("            hit: minecraft:block.stone.hit")
        lines.append("            step: minecraft:block.stone.step")
        lines.append("            fall: minecraft:block.stone.fall")
        lines.append("        state:")
        lines.append("          auto_state: leaves")
        lines.append(f"          model: waystones:block/{item_id}")
        lines.append("")

    # 配方所需的 warp_stone 物品（不可堆叠；长按右键 2 秒使用）
    # consumable 只用于维持客户端的“使用中”状态，真正的长按判定、冷却和拦截全部由插件
    # （settings.hold-right-click-millis / settings.warp-stone-cooldown-seconds）控制。
    # consume_seconds 必须大于插件长按时长：插件到达长按时间后会提前停止使用，客户端不会到达
    # 完成时刻，因此不会播放吃完食物的音效与粒子。
    # 不要在这里写 use_cooldown：插件会在 PlayerItemConsumeEvent 中取消消耗，取消后原版/CE
    # 的 use_cooldown 不会生效，冷却由插件单独负责。
    lines.append("  waystones:warp_stone:")
    lines.append("    material: minecraft:paper")
    lines.append("    data:")
    lines.append("      item_name: <!i><lang:item.waystones.warp_stone>")
    lines.append("      components:")
    lines.append("        minecraft:max_stack_size: 1")
    lines.append("        minecraft:consumable:")
    lines.append("          consume_seconds: 5.0")
    lines.append("          animation: bow")
    lines.append("    model: waystones:item/warp_stone")
    lines.append("")

    # 搜索图标物品（插件搜索按钮/铁砧输入槽使用）
    lines.append("  waystones:search_icon:")
    lines.append("    material: minecraft:paper")
    lines.append("    data:")
    lines.append("      item_name: <!i><lang:item.waystones.search_icon>")
    lines.append("    model: waystones:item/search_icon")
    lines.append("")

    path = pack / "configuration/item/waystones.yml"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines), encoding="utf-8")


def export_active_block_config(pack: Path):
    """
    普通传送石碑有“未激活/已激活”两个方块：
      - waystones:<variant>            未激活（灰色符文，带物品，可放置）
      - waystones:<variant>_active     已激活（彩色符文，无物品，由插件激活时替换）
    """
    lines = ["blocks:"]
    for item_id in WAYSTONES:
        block_id = f"{item_id}_active"
        lines.append(f"  waystones:{block_id}:")
        lines.append("    settings:")
        lines.append(f"      item: waystones:{item_id}")
        lines.append("      hardness: 3.0")
        lines.append("      resistance: 6.0")
        lines.append("      push_reaction: block")
        lines.append("      can_occlude: false")
        lines.append("      is_suffocating: false")
        lines.append("      is_view_blocking: false")
        lines.append("      is_redstone_conductor: false")
        lines.append("      use_shape_for_light_occlusion: false")
        lines.append("      propagate_skylight: true")
        lines.append("      sounds:")
        lines.append("        break: minecraft:block.stone.break")
        lines.append("        place: minecraft:block.stone.place")
        lines.append("        hit: minecraft:block.stone.hit")
        lines.append("        step: minecraft:block.stone.step")
        lines.append("        fall: minecraft:block.stone.fall")
        lines.append("    loot:")
        lines.append("      pools:")
        lines.append("        - rolls: 1")
        lines.append("          conditions:")
        lines.append("            - type: survives_explosion")
        lines.append("          entries:")
        lines.append("            - type: item")
        lines.append(f"              item: {yaml_quote('waystones:' + item_id)}")
        lines.append("    state:")
        lines.append("      auto_state: leaves")
        lines.append(f"      model: waystones:block/{block_id}")
        lines.append("")
    path = pack / "configuration/block/waystone_active.yml"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines), encoding="utf-8")


def export_recipe_config(assets: Path, pack: Path):
    src_recipes = assets.parent.parent / "data/waystones/recipe"
    lines = ["recipes:"]
    for name in RECIPES:
        src = src_recipes / f"{name}.json"
        if not src.exists():
            raise FileNotFoundError(src)
        data = load_json(src)
        rtype = data["type"]
        result = data["result"]
        result_id = result["id"]
        result_count = result.get("count", 1)

        lines.append(f"  waystones:{name}:")
        if rtype == "minecraft:crafting_shaped":
            lines.append("    type: shaped")
            lines.append("    category: misc")
            lines.append("    pattern:")
            for p in data["pattern"]:
                lines.append(f"      - {yaml_quote(p)}")
            lines.append("    ingredients:")
            for key, ing in data["key"].items():
                if isinstance(ing, str):
                    lines.append(f"      {key}: {yaml_quote(ing)}")
                elif isinstance(ing, list):
                    lines.append(f"      {key}:")
                    for v in ing:
                        lines.append(f"        - {yaml_quote(v)}")
                else:
                    raise ValueError(f"unsupported ingredient for {name}: {ing!r}")
        elif rtype == "minecraft:crafting_shapeless":
            lines.append("    type: shapeless")
            lines.append("    category: misc")
            lines.append("    ingredients:")
            for ing in data["ingredients"]:
                if isinstance(ing, str):
                    lines.append(f"      - {yaml_quote(ing)}")
                elif isinstance(ing, list):
                    lines.append("      -")
                    for v in ing:
                        lines.append(f"          - {yaml_quote(v)}")
                else:
                    raise ValueError(f"unsupported ingredient for {name}: {ing!r}")
        else:
            raise ValueError(f"unsupported recipe type for {name}: {rtype}")

        lines.append("    result:")
        lines.append(f"      id: {yaml_quote(result_id)}")
        lines.append(f"      count: {result_count}")
        lines.append("")

    path = pack / "configuration/recipe/waystones.yml"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines), encoding="utf-8")


def write_pack_meta(pack: Path, source_root: Path):
    (pack / "pack.yml").write_text(
        "namespace: waystones\n"
        "author: Waystones (exported for CraftEngine)\n"
        "version: 1.0.0\n"
        "description: Waystones waystone/sharestone blocks, items and recipes for CraftEngine\n"
        "enable: true\n",
        encoding="utf-8",
    )
    licenses = pack / "licenses"
    licenses.mkdir(parents=True, exist_ok=True)
    src_license = source_root / "LICENSE_Waystones"
    if src_license.exists():
        shutil.copy2(src_license, licenses / "Waystones-LICENSE.txt")


def main():
    if len(sys.argv) != 3:
        print(__doc__)
        raise SystemExit(2)
    # 参数1: assets/waystones 目录；参数2: 输出 pack 目录
    assets = Path(sys.argv[1]).resolve()
    pack = Path(sys.argv[2]).resolve()
    # 推断 mod 根目录（包含 assets/ data/ LICENSE_Waystones）
    mod_root = assets.parent.parent

    if pack.exists():
        shutil.rmtree(pack)
    pack.mkdir(parents=True, exist_ok=True)
    rp = pack / "resourcepack"

    export_block_models(assets, rp)
    export_item_models(assets, rp)
    export_lang(assets, rp)
    export_item_config(pack)
    export_active_block_config(pack)
    export_recipe_config(assets, pack)
    write_pack_meta(pack, mod_root)
    print(f"Exported CraftEngine pack to {pack}")


if __name__ == "__main__":
    main()
