"""Author the survival catalog. Run with --check to detect stale generated resources.

The original 33 definitions remain hand-authored. Outputs are vanilla resources,
so neither the build nor the game needs Python to load the pack.
"""
import argparse
import json
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = Path('common/src/main/datapack/data')
TEAM = DATA / 'teamlifebind'
GUIDE = Path('docs/survival-enchantments.md')
ROMAN = ('', 'I', 'II', 'III')


def mc(name):
    return '#minecraft:' + name[1:] if name.startswith('#') else 'minecraft:' + name


def team(name):
    return 'teamlifebind:' + name


@dataclass(frozen=True)
class Equipment:
    label: str
    catalyst: str
    supported: str | list
    slot: str = 'mainhand'
    book_only: bool = False


def armor_set(animal, metals):
    return [mc(metal + '_' + animal + '_armor') for metal in metals.split()]


equipment = {
    'sword': Equipment('剑', 'iron_ingot', mc('#swords')),
    'axe': Equipment('斧', 'flint', mc('#axes')),
    'spear': Equipment('长矛', 'stick', mc('#spears')),
    'mace': Equipment('重锤', 'breeze_rod', mc('#enchantable/mace')),
    'trident': Equipment('三叉戟', 'prismarine_shard', mc('#enchantable/trident')),
    'bow': Equipment('弓', 'string', mc('#enchantable/bow')),
    'crossbow': Equipment('弩', 'tripwire_hook', mc('#enchantable/crossbow')),
    'shield': Equipment('盾牌', 'oak_planks', mc('shield'), 'offhand', True),
    'helmet': Equipment('头盔', 'gold_ingot', mc('#enchantable/head_armor'), 'head'),
    'chestplate': Equipment('胸甲', 'iron_block', mc('#enchantable/chest_armor'), 'chest'),
    'leggings': Equipment('护腿', 'iron_chain', mc('#enchantable/leg_armor'), 'legs'),
    'boots': Equipment('靴子', 'leather', mc('#enchantable/foot_armor'), 'feet'),
    'elytra': Equipment('鞘翅', 'phantom_membrane', mc('elytra'), 'chest', True),
    'pickaxe': Equipment('镐', 'raw_iron', mc('#pickaxes')),
    'shovel': Equipment('锹', 'clay_ball', mc('#shovels')),
    'hoe': Equipment('锄', 'wheat', mc('#hoes')),
    'shears': Equipment('剪刀', 'white_wool', mc('shears'), book_only=True),
    'brush': Equipment('刷子', 'feather', mc('brush'), book_only=True),
    'rod': Equipment('钓鱼竿', 'cod', mc('#enchantable/fishing')),
    'horse': Equipment('马铠', 'golden_carrot', armor_set('horse', 'leather copper iron golden diamond netherite'), 'body', True),
    'wolf': Equipment('狼铠', 'armadillo_scute', mc('wolf_armor'), 'body', True),
    'horn': Equipment('山羊角', 'note_block', mc('goat_horn'), 'hand', True),
    'nautilus': Equipment('鹦鹉螺铠', 'nautilus_shell', armor_set('nautilus', 'copper iron golden diamond netherite'), 'body', True),
    'harness': Equipment('快乐恶魂挽具', 'ghast_tear', mc('#harnesses'), 'body', True),
    'spyglass': Equipment('望远镜', 'amethyst_shard', mc('spyglass'), 'hand', True),
}


@dataclass
class Entry:
    kind: str
    name: str
    ingredient: str
    text: str
    definition: dict
    group: str
    legacy: bool = False

    @property
    def label(self):
        return self.definition['description']['fallback']


entries = {}
files = {}


def output(path, value):
    if path in files:
        raise ValueError(f'Duplicate output: {path}')
    if not isinstance(value, str):
        value = json.dumps(value, ensure_ascii=False, indent=2) + '\n'
    files[path] = value


def legacy(kind, name, ingredient, description, group=''):
    definition = json.loads((ROOT / TEAM / 'enchantment' / (name + '.json')).read_bytes())
    entries[name] = Entry(kind, name, ingredient, description, definition, group, True)


def add(kind, name, label, ingredient, levels, description, effects, group='', slot=None):
    gear = equipment[kind]
    step = 10 if levels > 1 else 0
    definition = {
        'description': {'translate': 'enchantment.teamlifebind.' + name, 'fallback': label},
        'supported_items': gear.supported,
        'weight': 1,
        'max_level': levels,
        'min_cost': {'base': 9, 'per_level_above_first': step},
        'max_cost': {'base': 35, 'per_level_above_first': step},
        'anvil_cost': 2,
        'slots': [slot or gear.slot],
        'effects': effects,
    }
    if name in entries:
        raise ValueError(name)
    for modifier in effects.get(mc('attributes'), []):
        modifier['id'] = team('enchantment.' + name + '.' + modifier['attribute'].split(':')[1])
    entries[name] = Entry(kind, name, ingredient, description, definition, group)


def typed(kind, **options):
    return {'type': mc(kind), **options}


def linear(base, step):
    return typed('linear', base=base, per_level_above_first=step)


def entity(who='this', **fields):
    return typed('entity_properties', entity=who, predicate={mc(k): v for k, v in fields.items()})


def flag(name, who='this', state=True):
    return entity(who, flags={'is_' + name: state})


def has(effect, who='this'):
    return entity(who, effects={mc(effect): {}})


def entity_type(kind, who='this'):
    return entity(who, entity_type=mc(kind))


def location(**fields):
    return entity(location=fields)


def source(tag):
    return typed('damage_source_properties', predicate={'tags': [{'id': tag, 'expected': True}]})


def block(names, offset=0, **state):
    blocks = [mc(n) for n in names.split()] if ' ' in names else mc(names)
    return typed('location_check', offsetY=offset, predicate={'block': {'blocks': blocks, 'state': state}})


def surface(name):
    return entity(movement_affected_by={'block': {'blocks': mc(name)}})


def all_of(*conditions):
    return conditions[0] if len(conditions) == 1 else typed('all_of', terms=list(conditions))


def any_of(*conditions):
    return typed('any_of', terms=list(conditions))


def exclude(condition):
    return typed('inverted', term=condition)


def distance(**bounds):
    return entity('attacker', distance={'absolute': bounds})


def offhand(item, who='this'):
    return entity(who, equipment={'offhand': {'items': mc(item)}})


def sequence(*effects):
    return effects[0] if len(effects) == 1 else typed('all_of', effects=list(effects))


def effect_list(component, effect, *conditions, **targets):
    entry = dict(targets, effect=effect)
    if conditions:
        entry['requirements'] = all_of(*conditions)
    return {mc(component): [entry]}


def value(component, amount, *conditions):
    return effect_list(component, typed('add', value=amount), *conditions)


def attribute(name, amount, operation='add_value'):
    return {'attribute': mc(name), 'amount': amount, 'operation': operation}


def attributes(*modifiers):
    return {mc('attributes'): list(modifiers)}


def boost(name, amount):
    return attribute(name, amount, 'add_multiplied_total')


def status(name, seconds, amplifier=0):
    return typed('apply_mob_effect', to_apply=mc(name), min_duration=seconds, max_duration=seconds,
                 min_amplifier=amplifier, max_amplifier=amplifier)


def sound(name, pitch=1.2):
    return typed('play_sound', sound=mc(name), volume=0.55, pitch=pitch)


def attack(effect, *conditions, enchanted='attacker', affected='victim'):
    return effect_list('post_attack', effect, *conditions, enchanted=enchanted, affected=affected)


def tick(period, effect, *conditions):
    return effect_list('tick', effect, entity(periodic_tick=period), *conditions)


def function(name, *commands):
    output(TEAM / 'function' / (name + '.mcfunction'), '\n'.join(commands) + '\n')
    return typed('run_function', function=team(name))


def trigger(name, event, checks, *commands):
    # Match the item that caused the event, even with a second one in the other hand.
    key = 'rod' if event == 'fishing_rod_hooked' else 'item'
    checks[key] = {'predicates': {mc('enchantments'): [{'enchantments': team(name), 'levels': {'min': 1}}]}}
    output(TEAM / 'advancement' / (name + '.json'), {
        'criteria': {'use': {'trigger': mc(event), 'conditions': checks}},
        'rewards': {'function': team(name)},
    })
    function(name, 'advancement revoke @s only ' + team(name), *commands)
    return {}


def impulse(direction, scale, magnitude):
    return typed('apply_impulse', direction=direction, coordinate_scale=scale, magnitude=magnitude)


direct = typed('damage_source_properties', predicate={'is_direct': True})
arrow = entity_type('#arrows', 'direct_attacker')
thrown = entity_type('trident', 'direct_attacker')
smash = source(mc('#mace_smash'))
ranged = source(mc('#is_projectile'))
crouch = flag('sneaking')
sneak_key = entity(**{'type_specific/player': {'input': {'sneak': True}}})
ground = flag('on_ground')
water = flag('in_water')
flight = flag('fall_flying')
rain = typed('weather_check', raining=True)
storm = typed('weather_check', thundering=True)
sky = location(can_see_sky=True)
dark = location(light={'light': {'max': 5}})
night = typed('time_check', clock=mc('overworld'), period=24000, value={'min': 13000, 'max': 22999})
nether = location(dimension=mc('the_nether'))
end = location(dimension=mc('the_end'))
builder = entity(**{'type_specific/player': {'gamemode': ['survival', 'creative']}})
rider = entity(passenger={mc('entity_type'): mc('player')})
wear = typed('change_item_damage', amount=1)
chime = sound('block.amethyst_block.chime')
two = linear(1, 1)
four = linear(2, 2)
six = linear(3, 3)
targets = '@e[type=#teamlifebind:signal_targets,distance=..5]'
party = '@a[gamemode=!spectator,distance=..8]'


legacy('sword', 'starbrand', 'glowstone_dust',
       '直接击中目标后使其发光，三个等级依次持续 3、5、7 秒。')
legacy('bow', 'lightchaser', 'glowstone_dust',
       '箭击中已发光的目标时，每级获得 1 点箭矢伤害加成。', '箭锋')
legacy('pickaxe', 'prospectors_reach', 'copper_ingot',
       '主手持镐时，每级增加 0.5 格方块交互距离，最高增加 1.5 格。')
legacy('boots', 'high_step', 'ladder',
       '穿戴时增加 0.5 格跨步高度，普通玩家可以直接走上一格高的方块。')
legacy('leggings', 'surefooted', 'obsidian',
       '穿戴时每级增加 0.1 击退抗性，最高增加 0.3。')
legacy('crossbow', 'froststring', 'snowball',
       '弩箭命中后施加缓慢 I，持续 2、4、6 秒。使用烟花火箭时不触发。与悬矢互斥。', '弩药')
legacy('axe', 'rimecleaver', 'packed_ice',
       '直接击中带有缓慢的敌人，每级增加 2 点基础伤害。与锋利、亡灵杀手等原版伤害附魔互斥。', '斧刃')
legacy('trident', 'tidal_surge', 'kelp',
       '投出的三叉戟命中后，投手获得 3 或 5 秒海豚的恩惠，可以借机游近或撤离。')
legacy('mace', 'impact_guard', 'iron_block',
       '下落重击命中后，持锤者获得 2 或 4 秒抗性提升 I。与风爆互斥。', '锤势')
legacy('chestplate', 'counterguard', 'fermented_spider_eye',
       '穿戴者在潜行姿态下受到直接攻击时，使攻击者虚弱 3 或 5 秒。')
legacy('helmet', 'divers_lantern', 'glow_ink_sac',
       '接触水时每秒刷新 12 秒夜视，上岸后剩余时间自然结束。')
legacy('boots', 'wayfarer', 'bricks',
       '在土径、普通石砖或红砖方块上行走，移速提高 15% 或 30%。离开路面后恢复。')
legacy('pickaxe', 'miners_insight', 'lapis_lazuli',
       '挖掘原本产出经验的方块时，经验乘以 1.5 或 2，按原版整数结算。')
legacy('rod', 'raincaller', 'prismarine_crystals',
       '世界处于雨天且抛竿位置露天时，本次抛竿的钓鱼幸运增加 1 或 2 点。宝藏仍需满足原版开放水域条件。')
legacy('hoe', 'first_bloom', 'bone_meal',
       '主手持锄，在刚播种的耕地上潜行。每两秒检查一次脚下的小麦、胡萝卜、马铃薯或甜菜，将生长阶段从 0 推进到 2，消耗 1 点基础耐久。')
legacy('shield', 'arrow_ward', 'arrow',
       '副手持盾并潜行时，获得 3 或 6 点弹射物保护。即使箭从侧后方射来，也能得到减伤。')
legacy('spear', 'unseat', 'lead',
       '主手持矛直接刺中骑乘者，使其脱离坐骑。一次普通刺击就能把骷髅骑手和马分开。')
legacy('elytra', 'smoke_rider', 'campfire',
       '滑翔时掠过营火或灵魂营火上方的烟柱，翼下会扬起白雾并获得升力。平视穿过时升力最大，II 级更强。可沿航线放置点燃的营火，供低空滑翔时爬升。')
legacy('elytra', 'wing_buffer', 'obsidian',
       '滑翔撞墙时获得 4 或 8 点碰撞保护，可和乘烟装在同一副鞘翅上。')
legacy('shovel', 'trailblazer', 'brick',
       '主手持锹在草方块、泥土或砂土上潜行，每半秒将脚下两格半径内、上方为空气的同类地面铺成土径。每铺一片消耗 1 点基础耐久。')
legacy('brush', 'relic_echo', 'sand',
       '主手持刷在地面潜行。脚下正下方一到三格内有可疑的沙子或可疑的沙砾时，每两秒响起晶声，并在脚边闪出微粒。遗物保留在原位，可继续手动刷取。')
legacy('axe', 'branchbound', 'oak_log',
       '主手持斧，在原木顶面落脚或贴着树干站稳，每半秒刷新 2 秒跳跃提升 I 或 II，方便跳上另一根树枝。')
legacy('rod', 'river_angler', 'salmon',
       '玩家站在河流或冻河生物群系抛竿时，初始等待时间减少 2 或 4 秒。可与听雨搭配，在雨中的河岸同时获得速度和幸运。')
legacy('bow', 'signal_arrow', 'bell',
       '箭射中方块时发出铃声，使落点五格内的僵尸、骷髅、蜘蛛、苦力怕、幻翼及袭击成员等发光 4 秒。队友也能看到轮廓，可用同一把弓上的逐光追击。')
legacy('shears', 'hedge_harvest', 'sweet_berries',
       '主手持剪刀沿果篱潜行，每秒采收前后左右相邻的成熟甜浆果丛。每株通常掉落 2 至 3 个浆果，枝条回到生长阶段 1，可再次结果。从土径旁经过也能采收。')
legacy('horse', 'frost_ferry', 'ice',
       '骑马从岸上靠近水面时，周围裸露的水源结成霜冰。I、II 级半径分别为 2 和 3 格。可用于皮革、铜、铁、金、钻石和下界合金马铠，霜冰遵循原版融化规则。')
legacy('wolf', 'den_rest', 'white_carpet',
       '让穿着狼铠的狼坐在羊毛块或羊毛地毯上，每 5 秒恢复 4 点生命，即两颗心。')
legacy('horn', 'rally_call', 'sugar',
       '持续吹号时，每半秒为吹号者及其 8 格内的所有非旁观玩家刷新 3 秒速度 I。途中走进号手身边的人也能赶上下一次加速。', '号令')
legacy('shield', 'shield_riposte', 'blaze_powder',
       '用这面盾挡下攻击并实际消耗耐久时，获得 3 秒力量 I，适合收盾后立即反击。主手、副手均可触发。', '挡击')
legacy('pickaxe', 'tunnel_light', 'torch',
       '主手持镐、副手拿普通火把，在脚下亮度不高于 5 的地方潜行。每秒尝试将一支火把插在脚下，须有空位和有效支撑。生存模式每次成功放置消耗副手一支火把。')
legacy('helmet', 'air_reserve', 'soul_sand',
       '进入向上或向下的气泡柱，每半秒补足 8 或 16 秒水下呼吸。游出气泡柱后，剩余时间可用于探索下一段水道。')
legacy('crossbow', 'suspension_bolt', 'shulker_shell',
       '弩射出的箭命中后施加飘浮 I，I、II 级分别持续 2、3 秒。可把正在逼近的近战怪物抬离地面。与霜弦互斥。', '弩药')
legacy('boots', 'ground_anchor', 'shulker_shell',
       '受飘浮影响时按住潜行，解除飘浮并获得 4 或 6 秒缓降。每次成功解除额外消耗 1 点基础耐久。潜影贝子弹和悬矢造成的飘浮均可解除。')


# Melee. Status primers and finishers occupy different slots in each build.
add('sword', 'adder_fang', '蛇牙', 'spider_eye', 2, '近战命中施加 2／4 秒中毒 I。',
    attack(status('poison', four), direct), '剑印')
add('sword', 'ashen_scar', '烬痕', 'wither_rose', 2, '近战命中燃烧的目标，施加 2／4 秒凋零 I。',
    attack(status('wither', four), direct, flag('on_fire')), '剑印')
add('sword', 'hushed_blade', '伏刃', 'fermented_spider_eye', 2, '潜行近战命中，让目标虚弱 I 持续 3／6 秒。',
    attack(status('weakness', six), direct, flag('sneaking', 'attacker')), '剑印')
add('sword', 'wind_requiem', '风葬', 'wind_charge', 1, '近战为目标施加 10 秒蓄风。效果期间目标死亡会迸发一阵风。',
    attack(status('wind_charged', 10), direct), '剑印')
add('sword', 'venom_twist', '绞毒', 'poisonous_potato', 2, '近战击中已中毒的目标，基础伤害增加 1／2 点。',
    value('damage', two, direct, has('poison')), '剑势')
add('sword', 'seam_cut', '拆甲', 'iron_nugget', 2, '近战击中虚弱的目标，削减其护甲减伤率 10／20 个百分点。',
    value('armor_effectiveness', linear(-0.1, -0.1), direct, has('weakness')), '剑势')
add('sword', 'sky_reaper', '斩空', 'shulker_shell', 2, '近战击中正在飘浮的目标，基础伤害增加 2／4 点。',
    value('damage', four, direct, has('levitation')), '剑势')
add('sword', 'star_feast', '饮星', 'glistering_melon_slice', 2, '近战命中发光的目标，自己获得 3／5 秒生命恢复 I。',
    attack(sequence(status('regeneration', linear(3, 2)), chime), direct, has('glowing'), affected='attacker'), '剑势')
add('sword', 'duelist', '游刃', 'rabbit_foot', 2, '主手持剑时攻击速度提高 8%／16%。',
    attributes(boost('attack_speed', linear(.08, .08))), '剑格')
add('sword', 'long_guard', '长锋', 'bamboo', 2, '主手持剑时实体交互距离增加 0.25／0.5 格，攻击速度降低 10%。',
    attributes(attribute('entity_interaction_range', linear(.25, .25)), boost('attack_speed', -.1)), '剑格')
add('sword', 'paired_guard', '盾剑', 'oak_planks', 2, '主手持剑且副手持盾时，受到直接攻击获得 2／4 点保护。',
    value('damage_protection', four, direct, offhand('shield')), '剑格')
add('sword', 'grave_lore', '渡魂', 'bone', 2, '主手持剑击杀亡灵，掉落经验乘以 1.5／2。',
    effect_list('mob_experience', typed('multiply', factor=linear(1.5, .5)), entity_type('#undead')))

add('axe', 'coal_splitter', '劈火', 'blaze_powder', 2, '近战击中燃烧的目标，基础伤害增加 2／4 点。',
    value('damage', four, direct, flag('on_fire')), '斧刃')
add('axe', 'banner_breaker', '破旗', 'emerald', 2, '近战攻击袭击成员，基础伤害增加 2／4 点。',
    value('damage', four, direct, entity_type('#raiders')), '斧刃')
add('axe', 'cleft_root', '断根', 'hanging_roots', 2, '近战攻击脚踩泥巴或灵魂沙的目标，基础伤害增加 3／6 点。',
    value('damage', six, direct, any_of(surface('mud'), surface('soul_sand'))), '斧刃')
add('axe', 'splinter', '裂隙', 'pointed_dripstone', 2, '近战命中时给目标 3／6 秒挖掘疲劳 I。',
    attack(status('mining_fatigue', six), direct), '斧势')
add('axe', 'fell_stride', '伐步', 'sugar', 2, '近战命中站在地面的敌人，自己获得 2／4 秒速度 I。',
    attack(status('speed', four), direct, ground, affected='attacker'), '斧势')
add('axe', 'ember_bite', '燎木', 'charcoal', 2, '副手持普通火把时，斧的近战命中点燃目标 2／4 秒。',
    attack(typed('ignite', duration=four), direct, offhand('torch', 'attacker')), '斧势')
add('axe', 'canopy_saw', '冠伐', 'oak_leaves', 2, '主手持斧站在树叶上，每秒刷新 3 秒急迫 I／II。',
    tick(20, status('haste', 3, linear(0, 1)), ground, surface('#leaves')))
add('axe', 'timber_hook', '取材', 'stick', 1, '主手持斧时方块交互距离增加 1 格，实体交互距离减少 0.25 格。',
    attributes(attribute('block_interaction_range', 1), attribute('entity_interaction_range', -.25)))
add('axe', 'springwood', '树降', 'vine', 1, '主手持斧从树叶或原木上潜行起步，获得 4 秒缓降。',
    tick(10, status('slow_falling', 4), ground, crouch, any_of(surface('#leaves'), surface('#logs'))))

add('spear', 'saddle_lance', '骑突', 'golden_carrot', 2, '骑乘时直接刺击，基础伤害增加 1／2 点。',
    value('damage', two, direct, entity('attacker', vehicle={})), '矛锋')
add('spear', 'pike_wall', '拒马', 'oak_fence', 2, '直接攻击骑乘中的目标，基础伤害增加 2／4 点。可接挑鞍。',
    value('damage', four, direct, entity(vehicle={})), '矛锋')
add('spear', 'far_point', '极距', 'bamboo', 2, '直接攻击至少相距 3 格的目标，基础伤害增加 1／2 点。',
    value('damage', two, direct, distance(min=3)), '矛锋')
add('spear', 'snare_point', '钉足', 'cobweb', 2, '潜行刺中时给目标 2／3 秒缓慢 II。',
    attack(status('slowness', linear(2, 1), 1), direct, flag('sneaking', 'attacker')), '矛势')
add('spear', 'wake_lance', '破浪', 'heart_of_the_sea', 2, '身在水中直接刺中时，自己获得 3／6 秒力量 I。',
    attack(status('strength', six), direct, flag('in_water', 'attacker'), affected='attacker'), '矛势')
add('spear', 'vault_point', '挑空', 'shulker_shell', 1, '自己离地时直接刺中，让目标飘浮 2 秒。可换斩空剑追击。',
    attack(status('levitation', 2), direct, flag('on_ground', 'attacker', False)), '矛势')
braced = all_of(ground, crouch, exclude(entity(vehicle={})), flag('in_water', state=False))
add('spear', 'backstep', '撤步', 'rabbit_foot', 2, '站稳潜行刺击时向后跃开。II 级更远，额外消耗 1 点耐久。',
    effect_list('post_piercing_attack', sequence(wear, impulse([0, 0, -1], [1, 0, 1], linear(.48, .25)), chime), braced),
    '步法', 'hand')
add('spear', 'pole_vault', '撑跃', 'slime_ball', 2, '站稳潜行并平视刺击时向上跃起。II 级更高，额外消耗 1 点耐久。',
    effect_list('post_piercing_attack', sequence(wear, impulse([0, 1, 0], [0, 1, 0], linear(.55, .14)), chime), braced),
    '步法', 'hand')

def shockwave(name, commands, particle):
    return function(name, *commands, f'particle minecraft:{particle} ~ ~0.6 ~ 1.65 0.4 1.65 0.02 45',
                    'playsound minecraft:block.beacon.deactivate player @a[distance=..12] ~ ~ ~ 0.7 1.45')


add('mace', 'glacier_ring', '冰环', 'blue_ice', 1, '下落重击命中，让目标周围 5 格内的常见怪物缓慢 II 持续 4 秒。',
    attack(shockwave('glacier_ring', [f'effect give {targets} slowness 4 1 true'], 'snowflake'), smash), '锤势')
add('mace', 'fault_line', '地裂', 'pointed_dripstone', 1, '下落重击命中，让目标周围 5 格内的常见怪物飘浮 2 秒。',
    attack(shockwave('fault_line', [f'effect give {targets} levitation 2 0 true'], 'cloud'), smash), '锤势')
add('mace', 'rally_impact', '振军', 'golden_apple', 1, '下落重击命中，让落点 8 格内的非旁观玩家获得 5 秒生命恢复 I。',
    attack(shockwave('rally_impact', [f'effect give {party} regeneration 5 0 true'], 'happy_villager'), smash), '锤势')
add('mace', 'broken_bell', '丧钟', 'bell', 1, '下落重击命中，让目标周围 5 格内的常见怪物虚弱并发光 5 秒。',
    attack(shockwave('broken_bell', [f'effect give {targets} weakness 5 0 true',
                                     f'effect give {targets} glowing 5 0 true'], 'end_rod'), smash), '锤势')
add('mace', 'crystal_hammer', '崩晶', 'amethyst_shard', 2, '重击发光的目标，基础伤害增加 2／4 点。',
    value('damage', four, smash, has('glowing')), '锤面')
add('mace', 'gravity_well', '坠星', 'magma_cream', 2, '主手持锤时重力提高 15%／30%，适合加快落锤。',
    attributes(boost('gravity', linear(.15, .15))), '锤面')
add('mace', 'piton', '险落', 'feather', 2, '主手持锤时摔落伤害系数降低 15%／30%，重击落空时也能减轻摔伤。',
    attributes(boost('fall_damage_multiplier', linear(-.15, -.15))), '锤面')
add('mace', 'high_hammer', '蓄跃', 'rabbit_foot', 2, '主手持锤在地面潜行，每半秒刷新 2 秒跳跃提升 II／III。',
    tick(10, status('jump_boost', 2, linear(1, 1)), ground, crouch), '锤面')

add('trident', 'thunderhead', '雷首', 'lightning_rod', 2, '雷暴中投中露天目标，基础伤害增加 3／6 点。',
    value('damage', six, thrown, storm, sky), '戟锋')
add('trident', 'reef_hunter', '猎礁', 'prismarine_crystals', 2, '近战击中守卫者或远古守卫者，基础伤害增加 2／4 点。',
    value('damage', four, direct, any_of(entity_type('guardian'), entity_type('elder_guardian'))), '戟锋')
add('trident', 'undertow', '沉流', 'magma_block', 2, '投中水里的目标时，施加 2／4 秒缓慢 II。',
    attack(status('slowness', four, 1), thrown, water), '戟锋')
add('trident', 'brine_brand', '盐印', 'sea_pickle', 2, '投中目标时令其发光 5／9 秒，在混浊水域仍可追踪。',
    attack(status('glowing', linear(5, 4)), thrown), '戟术')
add('trident', 'gill_strike', '换气', 'pufferfish', 2, '水中近战命中时，自己获得 8／16 秒水下呼吸。',
    attack(status('water_breathing', linear(8, 8)), direct, flag('in_water', 'attacker'), affected='attacker'), '戟术')
add('trident', 'landfall', '登岸', 'sand', 2, '投中陆上的目标时，投手获得 3／6 秒速度 I。',
    attack(status('speed', six), thrown, exclude(water), affected='attacker'), '戟术')
add('trident', 'rain_oath', '雨誓', 'prismarine', 2, '世界下雨时，投出的三叉戟获得相当于忠诚 II／IV 的归返力。',
    value('trident_return_acceleration', four, rain), '归返')
add('trident', 'coral_guard', '珊卫', 'brain_coral', 2, '主手持戟抵挡守卫者、远古守卫者或投来的三叉戟时，获得 4／8 点保护。',
    value('damage_protection', linear(4, 4), any_of(thrown, entity_type('guardian', 'attacker'),
                                                   entity_type('elder_guardian', 'attacker'))))


# Arrow predicates use the projectile's stored weapon, including after a hand swap.
add('bow', 'longshot', '远狙', 'copper_ingot', 2, '箭命中时，射手距目标至少 24 格，箭的基础伤害增加 1／2 点。',
    value('damage', two, arrow, distance(min=24)), '箭锋')
add('bow', 'pinion_hunter', '猎空', 'phantom_membrane', 2, '箭命中离地且未入水的目标，箭的基础伤害增加 0.5／1 点。',
    value('damage', linear(.5, .5), arrow, exclude(ground), exclude(water)), '箭锋')
add('bow', 'moonshot', '月狩', 'glow_ink_sac', 2, '主世界夜晚射中露天目标，箭的基础伤害增加 0.5／1 点。',
    value('damage', linear(.5, .5), arrow, night, sky, location(dimension=mc('overworld'))), '箭锋')
add('bow', 'silk_arrow', '缚弦', 'cobweb', 1, '箭命中已发光的目标，使其缓慢 III 持续 2 秒。',
    attack(status('slowness', 2, 2), arrow, has('glowing')), '箭术')
add('bow', 'barbed_arrow', '荆矢', 'cactus', 2, '箭命中 12 格外的目标，施加 3／6 秒中毒 I。',
    attack(status('poison', six), arrow, distance(min=12)), '箭术')
add('bow', 'hunters_rhythm', '追风', 'sugar', 2, '箭命中时给射手 2／4 秒速度 II。',
    attack(status('speed', four, 1), arrow, affected='attacker'), '箭术')
add('bow', 'perch_shot', '栖箭', 'feather', 2, '箭命中时射手若仍在空中，获得 3／6 秒缓降。',
    attack(status('slow_falling', six), arrow, flag('on_ground', 'attacker', False), affected='attacker'), '箭术')
add('bow', 'forked_string', '三岔', 'prismarine_shard', 1, '潜行射击时向两侧各分出一箭，扇面半角 14°。站起恢复单发。',
    {**value('projectile_count', 2, crouch), **value('projectile_spread', 14, crouch)}, '弓弦')
add('bow', 'needle_string', '贯羽', 'pointed_dripstone', 2, '射出的箭可额外穿过 1／2 个目标。',
    value('projectile_piercing', two), '弓弦')
add('bow', 'relief_arrow', '援矢', 'glistering_melon_slice', 1, '箭射中方块，落点 4 格内的非旁观玩家获得 5 秒生命恢复 I。',
    effect_list('hit_block', shockwave('relief_arrow',
                ['effect give @a[gamemode=!spectator,distance=..4] regeneration 5 0 true'], 'heart'),
                entity_type('#arrows')))

add('crossbow', 'dimming_bolt', '遮目', 'ink_sac', 2, '弩箭命中后施加 2／3 秒失明。',
    attack(status('blindness', linear(2, 1)), arrow), '弩药')
add('crossbow', 'hex_bolt', '咒矢', 'fermented_spider_eye', 2, '弩箭命中后施加 3／6 秒虚弱 I。',
    attack(status('weakness', six), arrow), '弩药')
add('crossbow', 'blazing_quarrel', '燃簇', 'fire_charge', 2, '弩箭命中后点燃目标 3／6 秒，可换劈火斧追击。',
    attack(typed('ignite', duration=six), arrow), '弩药')
add('crossbow', 'web_bolt', '织网', 'cobweb', 1, '弩箭命中施加 10 秒盘丝。目标在效果期间死亡会留下蜘蛛网。',
    attack(status('weaving', 10), arrow), '弩药')
add('crossbow', 'close_quarters', '贴射', 'flint', 2, '命中时距目标不超过 5 格，弩箭基础伤害增加 0.5／1 点。',
    value('damage', linear(.5, .5), arrow, distance(max=5)), '弩机')
add('crossbow', 'gilded_bolt', '破卫', 'gold_nugget', 2, '弩箭射中主手或副手持盾的目标，基础伤害增加 1／2 点。格挡规则照常生效。',
    value('damage', two, arrow, any_of(offhand('shield'), entity(equipment={'mainhand': {'items': mc('shield')}}))), '弩机')
add('crossbow', 'split_rail', '密集', 'iron_nugget', 1, '多重射击的扇面半角从 10° 减至 5°，三箭在远处更集中。',
    value('projectile_spread', -5), '弩机')
add('crossbow', 'chill_zone', '冻域', 'blue_ice', 1, '弩箭击中方块，落点 5 格内的常见怪物缓慢 I 持续 4 秒。',
    effect_list('hit_block', shockwave('chill_zone', [f'effect give {targets} slowness 4 0 true'], 'snowflake'),
                entity_type('#arrows')), '落矢')
add('crossbow', 'bridge_flare', '接应', 'rabbit_foot', 1, '弩箭击中方块，落点 4 格内的非旁观玩家获得 6 秒跳跃提升 II。',
    effect_list('hit_block', shockwave('bridge_flare',
                ['effect give @a[gamemode=!spectator,distance=..4] jump_boost 6 1 true'], 'cloud'),
                entity_type('#arrows')), '落矢')


def block_hit(name, *commands):
    return trigger(name, 'item_durability_changed', {'delta': {'max': -1}}, *commands)


add('shield', 'rolling_guard', '转守', 'rabbit_foot', 1, '格挡耗耐久后获得 3 秒速度 II，便于绕到敌人背后。',
    block_hit('rolling_guard', 'effect give @s speed 3 1 true'), '挡击', 'hand')
add('shield', 'ice_parry', '冻返', 'packed_ice', 1, '格挡耗耐久时，周围 3 格内的常见怪物缓慢 II 持续 2 秒。',
    block_hit('ice_parry', 'effect give @e[type=#teamlifebind:signal_targets,distance=..3] slowness 2 1 true',
              'particle minecraft:snowflake ~ ~1 ~ 1 0.4 1 0.02 24'), '挡击', 'hand')
add('shield', 'guard_pulse', '守望', 'amethyst_shard', 1, '格挡耗耐久时，周围 4 格内的非旁观玩家获得 2 秒抗性提升 I。',
    block_hit('guard_pulse', 'effect give @a[distance=..4,gamemode=!spectator] resistance 2 0 true'), '挡击', 'hand')
add('shield', 'clear_guard', '洗咒', 'honeycomb', 1, '格挡耗耐久时解除自己的虚弱和缓慢。',
    block_hit('clear_guard', 'effect clear @s weakness', 'effect clear @s slowness'), '挡击', 'hand')
add('shield', 'blast_screen', '掩体', 'obsidian', 2, '副手持盾潜行时，爆炸伤害获得 3／6 点保护。',
    value('damage_protection', six, crouch, source(mc('#is_explosion'))), '盾壁')
add('shield', 'tower_shield', '塔盾', 'iron_block', 2, '副手持盾时增加 2／4 点护甲，移速降低 8%。',
    attributes(attribute('armor', four), boost('movement_speed', -.08)), '盾壁')
add('shield', 'parapet', '垛口', 'stone_bricks', 2, '副手持盾时增加 25%／50% 爆炸击退抗性。',
    attributes(attribute('explosion_knockback_resistance', linear(.25, .25))), '盾壁')


# Armor. Cures check the effect before spending durability, including while the key is held.
def cure(name, debuff, reward):
    clear = function(name, 'effect clear @s minecraft:' + debuff)
    return tick(5, sequence(clear, reward, wear, chime), sneak_key, has(debuff))


def protection(tag_name, damage_types, amount):
    output(TEAM / 'tags/damage_type' / (tag_name + '.json'), {'values': [mc(t) for t in damage_types.split()]})
    return value('damage_protection', amount, source('#' + team(tag_name)))


def retaliate(effect, *conditions, target='attacker'):
    return attack(effect, *conditions, enchanted='victim', affected=target)


add('helmet', 'owl_sight', '枭视', 'golden_carrot', 1, '主世界夜晚露天潜行，每秒刷新 14 秒夜视。',
    tick(20, status('night_vision', 14), crouch, night, sky, location(dimension=mc('overworld'))), '目镜')
add('helmet', 'cave_spark', '烛瞳', 'torch', 1, '副手拿普通火把且头顶有遮挡时，每秒刷新 14 秒夜视。',
    tick(20, status('night_vision', 14), offhand('torch'), exclude(sky)), '目镜')
add('helmet', 'clear_sight', '开明', 'milk_bucket', 1, '失明时按潜行，消耗 1 点耐久解除失明，获得 12 秒夜视。',
    cure('clear_sight', 'blindness', status('night_vision', 12)), '目镜')
add('helmet', 'deep_echo', '暗哨', 'echo_shard', 1, '受黑暗影响时，每 2 秒标记 12 格内的监守者，使其发光 3 秒。',
    tick(40, function('deep_echo', 'effect give @e[type=minecraft:warden,distance=..12] glowing 3 0 true'),
         has('darkness')), '目镜')
add('helmet', 'quarry_helm', '矿盔', 'anvil', 2, '被铁砧、掉落方块或钟乳石砸伤时，获得 5／10 点保护。',
    protection('overhead', 'falling_anvil falling_block falling_stalactite', linear(5, 5)))
add('helmet', 'gill_filter', '滤鳃', 'sponge', 2, '溺水伤害获得 4／8 点保护。',
    value('damage_protection', linear(4, 4), source(mc('#is_drowning'))))
add('helmet', 'clean_air', '醒脑', 'sugar', 1, '反胃时按潜行，消耗 1 点耐久解除反胃，获得 5 秒速度 I。',
    cure('clean_air', 'nausea', status('speed', 5)))
add('helmet', 'watchtower', '瞭望', 'scaffolding', 1, '在 Y≥96 的露天地面潜行，每 3 秒标记 20 格内的幻翼和劫掠者 4 秒。',
    tick(60, function('watchtower', 'effect give @e[type=minecraft:phantom,distance=..20] glowing 4 0 true',
                      'effect give @e[type=minecraft:pillager,distance=..20] glowing 4 0 true'),
         ground, crouch, location(position={'y': {'min': 96}}, can_see_sky=True)))
add('helmet', 'witchglass', '秘镜', 'dragon_breath', 2, '魔法、间接魔法或龙息伤害获得 3／6 点保护。',
    protection('arcane', 'magic indirect_magic dragon_breath', six))

add('chestplate', 'iron_heart', '铁心', 'golden_apple', 2, '穿戴时最大生命增加 2／4 点，移速降低 5%。',
    attributes(attribute('max_health', four), boost('movement_speed', -.05)), '护心')
add('chestplate', 'laminate', '叠甲', 'diamond', 2, '穿戴时盔甲韧性增加 2／4 点。',
    attributes(attribute('armor_toughness', four)), '护心')
add('chestplate', 'river_mail', '水甲', 'prismarine', 2, '穿戴者身在水中时获得 2／4 点保护。',
    value('damage_protection', four, water), '护心')
add('chestplate', 'cinder_mail', '余焰', 'magma_cream', 2, '燃烧时间缩短 20%／40%。',
    attributes(boost('burning_time', linear(-.2, -.2))), '护心')
add('chestplate', 'tracer_mail', '溯源', 'spectral_arrow', 2, '被弹射物击中，让射手发光 4／8 秒。',
    retaliate(status('glowing', linear(4, 4)), ranged), '反击')
add('chestplate', 'smoke_veil', '烟遁', 'ink_sac', 2, '被直接击中时，自身获得 2／4 秒隐身。身上装备仍可见。',
    retaliate(status('invisibility', four), direct, target='victim'), '反击')
add('chestplate', 'frost_thorn', '霜棘', 'snowball', 2, '被直接击中时，攻击者缓慢 I 持续 2／4 秒。',
    retaliate(status('slowness', four), direct), '反击')
add('chestplate', 'antivenom', '祛毒', 'honeycomb', 1, '中毒时按潜行，消耗 1 点耐久解毒，获得 3 秒生命恢复 I。',
    cure('antivenom', 'poison', status('regeneration', 3)))

add('leggings', 'ford_runner', '涉水', 'seagrass', 2, '水中移动效率增加 0.15／0.3，最高为 1。',
    attributes(attribute('water_movement_efficiency', linear(.15, .15))), '身法')
add('leggings', 'marsh_runner', '脱困', 'mud', 2, '地面移动效率增加 0.25／0.5，减轻灵魂沙等地面的减速。',
    attributes(attribute('movement_efficiency', linear(.25, .25))), '身法')
add('leggings', 'relay_runner', '接力', 'sugar', 1, '疾跑时每秒给 4 格内其他非旁观玩家刷新 2 秒速度 I。',
    tick(20, function('relay_runner', 'effect give @a[distance=0.01..4,gamemode=!spectator] speed 2 0 true'),
         flag('sprinting')), '身法')
add('leggings', 'balanced_load', '稳骑', 'saddle', 2, '骑乘时获得 2／4 点保护。',
    value('damage_protection', four, entity(vehicle={})), '腿甲')
add('leggings', 'flank_guard', '游卫', 'arrow', 2, '疾跑中受到弹射物伤害时获得 3／6 点保护。',
    value('damage_protection', six, flag('sprinting'), ranged), '腿甲')
add('leggings', 'briar_patch', '荆衣', 'sweet_berries', 2, '仙人掌、甜浆果丛和荆棘反伤获得 5／10 点保护。',
    protection('briars', 'cactus sweet_berry_bush thorns', linear(5, 5)), '腿甲')
add('leggings', 'second_wind', '疾醒', 'rabbit_foot', 1, '受缓慢影响时按潜行，消耗 1 点耐久解除缓慢，获得 3 秒跳跃提升 I。',
    cure('second_wind', 'slowness', status('jump_boost', 3)))
add('leggings', 'camp_rest', '围炉', 'campfire', 1, '在营火烟柱中站稳潜行，每 5 秒获得 4 秒生命恢复 I。',
    tick(100, status('regeneration', 4), crouch, ground, location(smokey=True)))

def stride(name, condition, attr, amount, operation='add_multiplied_total'):
    modifier = typed('attribute', id=team('enchantment.' + name), **attribute(attr, amount, operation))
    return effect_list('location_changed', modifier, ground, condition)


add('boots', 'sand_skimmer', '踏沙', 'sand', 2, '走上沙子或红沙时移速提高 12%／24%。',
    stride('sand_skimmer', surface('#sand'), 'movement_speed', linear(.12, .12)), '履面')
add('boots', 'leaf_skip', '凌叶', 'oak_leaves', 2, '走上树叶时跳跃力度提高 15%／30%。',
    stride('leaf_skip', surface('#leaves'), 'jump_strength', linear(.15, .15)), '履面')
add('boots', 'ice_skater', '冰驰', 'blue_ice', 2, '走上冰、蓝冰、浮冰或霜冰时移速提高 10%／20%。',
    stride('ice_skater', surface('#ice'), 'movement_speed', linear(.10, .10)), '履面')
add('boots', 'roof_walker', '踏檐', 'oak_slab', 1, '走上台阶方块时潜行速度增加 0.3，方便在屋顶搭建。',
    stride('roof_walker', surface('#slabs'), 'sneaking_speed', .3, 'add_value'), '履面')
add('boots', 'lunar_step', '月步', 'end_stone', 2, '在末地离地后，每秒刷新 2 秒缓降和跳跃提升 I／II。',
    tick(20, sequence(status('slow_falling', 2), status('jump_boost', 2, linear(0, 1))),
         end, exclude(ground), exclude(flight)), '跃步')
add('boots', 'spring_heel', '弹步', 'slime_ball', 2, '跳跃力度提高 8%／16%，安全落差增加 1 格。',
    attributes(boost('jump_strength', linear(.08, .08)), attribute('safe_fall_distance', 1)), '跃步')
add('boots', 'soft_landing', '轻坠', 'hay_block', 2, '穿戴时安全落差增加 2／4 格。',
    attributes(attribute('safe_fall_distance', four)), '跃步')
add('boots', 'ember_sole', '隔热', 'magma_block', 1, '免疫岩浆块的热地面伤害和营火灼伤。',
    effect_list('damage_immunity', {}, source('#teamlifebind:hot_ground')))
output(TEAM / 'tags/damage_type/hot_ground.json', {'values': [mc('hot_floor'), mc('campfire')]})
add('boots', 'snow_lining', '绒垫', 'white_wool', 2, '受到冻伤时获得 6／12 点保护。',
    value('damage_protection', linear(6, 6), source(mc('#is_freezing'))))
add('boots', 'pearl_step', '折跃', 'ender_pearl', 2, '末影珍珠传送造成的伤害获得 5／10 点保护。',
    protection('pearl', 'ender_pearl', linear(5, 5)))

def thrust(name, conditions, direction, scale, force, particle):
    exhaust = function(name, f'particle minecraft:{particle} ~ ~ ~ 0.25 0.14 0.25 0.05 16')
    return tick(20, sequence(impulse(direction, scale, force), exhaust, wear),
                flight, sneak_key, *conditions)


add('elytra', 'jetstream', '顺风', 'wind_charge', 2, '滑翔时按住潜行，每秒沿视线加速一次并消耗 1 点耐久。II 级推力更强。',
    thrust('jetstream', [], [0, 0, 1], [1, 1, 1], linear(.46, .22), 'cloud'), '翼控')
add('elytra', 'thermal', '热升', 'blaze_powder', 2, '在下界滑翔时按潜行，每秒借热流上升并消耗 1 点耐久。平视升力最大。',
    thrust('thermal', [nether], [0, 1, 0], [0, 1, 0], linear(.75, .25), 'flame'), '翼控')
add('elytra', 'wing_brake', '逆风', 'feather', 1, '向前滑翔时按潜行，每秒施加一次向后的水平推力，适合减速进场，消耗 1 点耐久。',
    thrust('wing_brake', [], [0, 0, -1], [1, 0, 1], .45, 'cloud'), '翼控')
add('elytra', 'flight_beacon', '航灯', 'sea_lantern', 1, '滑翔时发光并拖出亮点，同行者可以看见你的航迹。',
    tick(10, sequence(status('glowing', 1), function('flight_beacon',
         'particle minecraft:end_rod ~ ~ ~ 0.2 0.15 0.2 0.01 5')), flight))
add('elytra', 'storm_sail', '雷翼', 'lightning_rod', 1, '滑翔中免疫闪电直接伤害，并在雷暴期间获得 5 点弹射物保护。',
    {**effect_list('damage_immunity', {}, flight, source(mc('#is_lightning'))),
     **value('damage_protection', 5, flight, storm, ranged)})
add('elytra', 'canvas_mail', '铠翼', 'iron_ingot', 2, '穿戴时增加 2／4 点护甲，地面移速降低 6%。',
    attributes(attribute('armor', four), boost('movement_speed', -.06)))


# Tools. Probes sample a bounded number of blocks and only run on equipped tools.
def survey(name, block_id, steps, label, color):
    commands = []
    for step in range(1, steps + 1):
        message = json.dumps({'text': f'{label} · {step} 格', 'color': color}, ensure_ascii=False)
        commands.append(f'execute anchored eyes positioned ^ ^ ^{step} if block ~ ~ ~ {block_id} '
                        f'run return run title @s actionbar {message}')
    return tick(20, function(name, *commands), crouch, entity_type('player'))


add('pickaxe', 'ore_sight', '辨矿', 'amethyst_shard', 1, '主手持镐潜行，每秒沿视线逐格探测 4 格，显示最近的矿石距离。可透过岩壁。',
    survey('ore_sight', '#minecraft:ores', 4, '矿石', 'aqua'), '探针')
add('pickaxe', 'magma_sense', '探熔', 'magma_cream', 1, '主手持镐潜行，每秒沿视线逐格探测 6 格，提示最近的熔岩距离。',
    survey('magma_sense', 'minecraft:lava', 6, '熔岩', 'gold'), '探针')
add('pickaxe', 'deep_drill', '深钻', 'deepslate', 2, '持镐深入 Y≤0 的区域，每秒刷新 3 秒急迫 I／II。',
    tick(20, status('haste', 3, linear(0, 1)), location(position={'y': {'max': 0}})), '钻头')
add('pickaxe', 'wet_drill', '潜凿', 'prismarine', 2, '主手持镐时，水下挖掘速度乘以 2／3。',
    attributes(boost('submerged_mining_speed', two)), '钻头')
add('pickaxe', 'clear_stroke', '破瘴', 'milk_bucket', 1, '挖掘疲劳时持镐按潜行，消耗 1 点耐久解除疲劳，并获得 3 秒急迫 I。',
    cure('clear_stroke', 'mining_fatigue', status('haste', 3)), '钻头')
add('pickaxe', 'orb_magnet', '聚灵', 'lapis_block', 1, '主手持镐潜行，每秒把 6 格内最多 16 个经验球引到脚边。',
    tick(20, function('orb_magnet', 'tp @e[type=minecraft:experience_orb,distance=1..6,sort=nearest,limit=16] @s'),
         crouch, builder))
add('pickaxe', 'pit_canary', '矿哨', 'gunpowder', 1, '主手持镐在亮度≤5 处，每 2 秒标记 8 格内的苦力怕，使其发光 3 秒。',
    tick(40, function('pit_canary', 'effect give @e[type=minecraft:creeper,distance=..8] glowing 3 0 true'), dark))

def replace(name, offset=0):
    return typed('replace_block', offset=[0, offset, 0], block_state={'id': mc(name)},
                 predicate=typed('would_survive', state=mc(name)), trigger_game_event=mc('block_place'))


def cultivate(soil, crops, raised=False):
    # Feet are *inside* farmland and soul sand, but above full blocks.
    height = int(raised)
    rules = []
    for seed, crop in crops.items():
        charge_name = 'plant/' + crop
        charge = function(charge_name,
                          f'execute if block ~ ~{height} ~ minecraft:{crop} unless entity @s[gamemode=creative] '
                          f'if items entity @s weapon.offhand minecraft:{seed} '
                          'run item modify entity @s weapon.offhand teamlifebind:consume_one')
        placed = sequence(replace(crop, height), charge)
        rule = tick(5, placed, crouch, ground, builder, offhand(seed), block(soil, height - 1), block('#air', height))
        rules.extend(rule[mc('tick')])
    return {mc('tick'): rules}


add('shovel', 'forester', '植林', 'oak_sapling', 1, '在草方块、泥土或灰化土上潜行，每 0.25 秒在脚下空位种下副手的橡树、白桦或云杉树苗。',
    cultivate('grass_block dirt podzol', {s: s for s in ['oak_sapling', 'birch_sapling', 'spruce_sapling']}), '地作')
add('shovel', 'mud_mason', '拌泥', 'water_bucket', 1, '副手持水桶在泥土或砂土上潜行，每秒把脚下方块浸成泥巴，每块消耗 1 点耐久。',
    tick(20, sequence(replace('mud', -1), wear, sound('block.mud.place')), builder, ground, crouch,
         offhand('water_bucket'), block('dirt coarse_dirt', -1)), '地作')
add('shovel', 'snow_plow', '清雪', 'snowball', 1, '在地面潜行，每半秒清掉脚下一层薄雪，每次消耗 1 点耐久。厚雪保留。',
    tick(10, sequence(replace('air'), wear, sound('block.snow.break')), builder, ground, crouch, block('snow', layers='1')), '地作')
add('shovel', 'dune_shovel', '淘沙', 'sand', 2, '主手持锹站在沙子或红沙上，每秒获得 3 秒急迫 I／II。',
    tick(20, status('haste', 3, linear(0, 1)), surface('#sand'), ground))
add('shovel', 'earthwork', '筑堤', 'scaffolding', 2, '主手持锹时，方块交互距离增加 0.5／1 格，潜行速度增加 0.1。',
    attributes(attribute('block_interaction_range', linear(.5, .5)), attribute('sneaking_speed', .1)))

add('hoe', 'seed_drill', '条播', 'wheat_seeds', 1, '在空耕地上潜行，每 0.25 秒播下副手的小麦种子、甜菜种子、胡萝卜或马铃薯。可配春醒。',
    cultivate('farmland', {'wheat_seeds':'wheat', 'beetroot_seeds':'beetroots', 'carrot':'carrots', 'potato':'potatoes'}, True))
add('hoe', 'red_nursery', '赤圃', 'nether_wart', 1, '在空灵魂沙上潜行，每 0.25 秒种下副手的下界疣。',
    cultivate('soul_sand', {'nether_wart':'nether_wart'}, True))
add('hoe', 'vineyard', '瓜田', 'pumpkin_seeds', 1, '在空耕地上潜行，每 0.25 秒种下副手的南瓜种子或西瓜种子。',
    cultivate('farmland', {'pumpkin_seeds':'pumpkin_stem', 'melon_seeds':'melon_stem'}, True))
add('hoe', 'irrigation', '灌溉', 'water_bucket', 1, '副手持水桶在完全干燥的耕地上潜行，每半秒补满脚下耕地的湿度，每次消耗 1 点耐久。',
    tick(10, sequence(typed('set_block_properties', properties={'moisture':'7'}), wear, sound('item.bucket.empty')),
         builder, crouch, ground, offhand('water_bucket'), block('farmland', moisture='0')))
add('hoe', 'furrow', '翻畦', 'dirt', 1, '副手持小麦种子，在露空的草方块或泥土上潜行，每半秒耕一格，消耗 1 点耐久。可接条播。',
    tick(10, sequence(replace('farmland', -1), wear, sound('item.hoe.till')), builder, ground, crouch,
         offhand('wheat_seeds'), block('#air'), block('grass_block dirt', -1)))
add('hoe', 'harvest_walk', '收禾', 'hay_block', 1, '在耕地上潜行，每半秒收割脚下成熟的小麦、胡萝卜、马铃薯或甜菜，每次消耗 1 点耐久。掉落按手采计算。',
    tick(10, sequence(function('harvest_walk', 'setblock ~ ~1 ~ minecraft:air destroy'), wear),
         builder, ground, crouch, block('farmland'),
         any_of(block('wheat carrots potatoes', 1, age='7'), block('beetroots', 1, age='3'))))

add('shears', 'silk_path', '剪缚', 'cobweb', 1, '主手持剪刀在蜘蛛网中按潜行，每半秒剪掉脚下的网并按主手工具掉落，消耗 1 点耐久。',
    tick(10, sequence(function('silk_path', 'loot spawn ~ ~ ~ mine ~ ~ ~ mainhand', 'setblock ~ ~ ~ air'), wear),
         sneak_key, builder, block('cobweb')))
add('shears', 'meadow_loom', '牧铃', 'bell', 1, '主手持剪刀、副手拿小麦潜行，每 2 秒让 16 格内的羊发光 3 秒。',
    tick(40, function('meadow_loom', 'effect give @e[type=minecraft:sheep,distance=..16] glowing 3 0 true'), crouch, offhand('wheat')))
add('shears', 'topiary', '修枝', 'oak_leaves', 2, '主手持剪刀时方块交互距离增加 0.75／1.5 格。',
    attributes(attribute('block_interaction_range', linear(.75, .75))))
add('shears', 'garden_row', '花畦', 'poppy', 1, '在草方块或泥土上潜行，每 0.25 秒种下副手的虞美人、蒲公英、矢车菊或滨菊。',
    cultivate('grass_block dirt', {s: s for s in ['poppy', 'dandelion', 'cornflower', 'oxeye_daisy']}))

add('brush', 'vault_whisper', '探库', 'trial_key', 1, '主手持刷潜行，每秒沿视线探测 8 格，提示最近的宝库距离。',
    survey('vault_whisper', 'minecraft:vault', 8, '宝库', 'aqua'), '探针')
add('brush', 'spawner_echo', '辨笼', 'mossy_cobblestone', 1, '主手持刷潜行，每秒沿视线探测 6 格，提示普通刷怪笼的距离。',
    survey('spawner_echo', 'minecraft:spawner', 6, '刷怪笼', 'gold'), '探针')
add('brush', 'tidal_sift', '潜淘', 'nautilus_shell', 1, '持刷在水中实际刷取时，每秒获得 8 秒水下呼吸。',
    trigger('tidal_sift', 'using_item', {'player': all_of(entity(periodic_tick=20), water)},
            'effect give @s water_breathing 8 0 true'), slot='hand')
add('brush', 'armadillo_trail', '寻甲', 'armadillo_scute', 1, '主手持刷站稳潜行，每 2 秒标记 12 格内的犰狳，使其发光 3 秒。',
    tick(40, function('armadillo_trail', 'effect give @e[type=minecraft:armadillo,distance=..12] glowing 3 0 true'), ground, crouch))

add('rod', 'moon_float', '夜漂', 'glow_ink_sac', 2, '主世界夜晚露天抛竿，钓鱼幸运增加 1／2 点。',
    value('fishing_luck_bonus', two, night, sky, location(dimension=mc('overworld'))), '钓场')
add('rod', 'bluewater', '深钓', 'nautilus_shell', 2, '在深海生物群系抛竿，钓鱼幸运增加 1／2 点。',
    value('fishing_luck_bonus', two, location(biomes=mc('#is_deep_ocean'))), '钓场')
add('rod', 'boat_cast', '舟钓', 'oak_boat', 2, '坐在船里抛竿，初始等待时间减少 2／4 秒。',
    value('fishing_time_reduction', four, entity(vehicle={mc('entity_type'):mc('#boat')})), '钓法')
add('rod', 'cave_fisher', '洞钓', 'glow_berries', 2, '头顶有遮挡且 Y≤48 时抛竿，初始等待时间减少 3／6 秒。',
    value('fishing_time_reduction', six, location(position={'y': {'max':48}}, can_see_sky=False)), '钓法')
add('rod', 'angler_meal', '渔餐', 'cooked_cod', 1, '钓到鳕鱼或鲑鱼时，获得瞬间饱和 I，并保留渔获。',
    trigger('angler_meal', 'fishing_rod_hooked', {'item': {'items': [mc('cod'),mc('salmon')]}},
            'effect give @s saturation 1 0 true'), slot='hand')
add('rod', 'puffer_elixir', '豚息', 'pufferfish', 1, '钓到河豚时获得 60 秒水下呼吸，可随即潜水。',
    trigger('puffer_elixir', 'fishing_rod_hooked', {'item': {'items': mc('pufferfish')}},
            'effect give @s water_breathing 60 0 true'), slot='hand')


# Companions and instruments. Passenger effects run on passengers, not by proximity.
def passengers(name, effect, seconds, *conditions):
    grant = function(name, f'execute on passengers if entity @s[type=minecraft:player] run effect give @s {effect} {seconds} 0 true')
    return tick(20, grant, rider, *conditions)


add('horse', 'wind_mane', '风鬃', 'sugar', 2, '马的移动速度提高 10%／20%。',
    attributes(boost('movement_speed', linear(.1, .1))), '马步')
add('horse', 'leaping_mane', '越涧', 'rabbit_foot', 2, '马的跳跃力度提高 10%／20%，安全落差增加 2 格。',
    attributes(boost('jump_strength', linear(.1, .1)), attribute('safe_fall_distance', 2)), '马步')
add('horse', 'crag_walker', '攀崖', 'andesite', 1, '马的跨步高度增加 1 格，可以走上两格高的台地。',
    attributes(attribute('step_height', 1)), '马步')
add('horse', 'cavalier', '骑卫', 'iron_ingot', 1, '马有玩家骑乘时，每秒为骑手刷新 2 秒抗性提升 I。',
    passengers('cavalier', 'resistance', 2), '鞍术')
add('horse', 'fire_mane', '火鬃', 'magma_cream', 1, '在下界骑马，每秒给马和骑手刷新 3 秒抗火。',
    tick(20, sequence(status('fire_resistance', 3), function('fire_mane',
         'execute on passengers if entity @s[type=minecraft:player] run effect give @s fire_resistance 3 0 true')), rider, nether), '鞍术')

add('wolf', 'bloodhound', '猎嗅', 'bone', 1, '狼选定攻击目标后，每秒令该目标发光 2 秒。',
    tick(20, function('bloodhound', 'execute on target run effect give @s glowing 2 0 true'), entity(targeted_entity={})), '狼猎')
add('wolf', 'pack_fangs', '利齿', 'rabbit_hide', 2, '狼的攻击伤害增加 1／2 点。',
    attributes(attribute('attack_damage', two)), '狼猎')
add('wolf', 'trail_hound', '驰猎', 'rabbit_foot', 2, '狼的移速提高 10%／20%，跨步高度增加 0.5 格。',
    attributes(boost('movement_speed', linear(.1, .1)), attribute('step_height', .5)), '狼猎')
add('wolf', 'pack_bond', '护主', 'golden_apple', 1, '狼有攻击目标且主人在 6 格内时，每秒给主人刷新 2 秒抗性提升 I。',
    tick(20, function('pack_bond', 'execute on owner if entity @s[distance=..6] run effect give @s resistance 2 0 true'),
         entity(targeted_entity={})))
add('wolf', 'rescue_coat', '救生', 'pufferfish', 1, '狼入水后获得水下呼吸，并发光方便寻找。离水后持续 3 秒。',
    tick(20, sequence(status('water_breathing', 3), status('glowing', 3)), water))

def sounding(name, *commands):
    return trigger(name, 'using_item', {'player': entity(periodic_tick=10)}, *commands)


add('horn', 'siege_call', '破阵', 'emerald', 1, '吹号期间，每半秒使 8 格内的袭击成员虚弱 II、发光，持续 5 秒。',
    sounding('siege_call', 'effect give @e[type=#minecraft:raiders,distance=..8] weakness 5 1 true',
             'effect give @e[type=#minecraft:raiders,distance=..8] glowing 5 0 true'), '号令')
add('horn', 'clear_call', '破晓', 'sunflower', 1, '吹号期间，每半秒解除 8 格内非旁观玩家的黑暗和失明。',
    sounding('clear_call', f'effect clear {party} darkness', f'effect clear {party} blindness'), '号令')
add('horn', 'work_song', '号子', 'raw_iron', 1, '吹号期间，每半秒给 8 格内非旁观玩家刷新 6 秒急迫 I。',
    sounding('work_song', f'effect give {party} haste 6 0 true'), '号令')
add('horn', 'shepherd_song', '牧歌', 'hay_block', 1, '吹号期间，每半秒给 8 格内的狼和马刷新 5 秒生命恢复 I。',
    sounding('shepherd_song', 'effect give @e[type=minecraft:wolf,distance=..8] regeneration 5 0 true',
             'effect give @e[type=minecraft:horse,distance=..8] regeneration 5 0 true'), '号令')

add('nautilus', 'reef_lens', '礁灯', 'sea_lantern', 1, '坐骑在水中时，每秒给骑手刷新 14 秒夜视。',
    passengers('reef_lens', 'night_vision', 14, water))
add('nautilus', 'divers_bell', '潜钟', 'prismarine_crystals', 1, '坐骑在水中时，每秒给骑手刷新 12 秒潮涌能量，下骑后可继续水下开采。',
    passengers('divers_bell', 'conduit_power', 12, water))
add('nautilus', 'reef_sonar', '海哨', 'prismarine_shard', 1, '有玩家骑乘时，每 2 秒令 14 格内的守卫者、远古守卫者和溺尸发光 3 秒。',
    tick(40, function('reef_sonar', *[f'effect give @e[type=minecraft:{mob},distance=..14] glowing 3 0 true'
         for mob in ('guardian', 'elder_guardian', 'drowned')]), rider))

add('harness', 'cloud_ferry', '云渡', 'feather', 1, '快乐恶魂每秒给背上的玩家乘客刷新 6 秒缓降，落地前可提前离座。',
    passengers('cloud_ferry', 'slow_falling', 6))
add('harness', 'trade_wind', '信风', 'wind_charge', 2, '快乐恶魂的飞行速度提高 12%／24%。',
    attributes(boost('flying_speed', linear(.12, .12))))
add('harness', 'sky_crane', '云台', 'scaffolding', 1, '每秒给快乐恶魂正上方 4 格处、半径 4 格内的非旁观玩家刷新 3 秒急迫 II，便于高空施工。',
    tick(20, function('sky_crane',
         'execute positioned ~ ~4 ~ run effect give @a[distance=..4,gamemode=!spectator] haste 3 1 true')))

add('spyglass', 'star_lens', '星镜', 'glow_ink_sac', 1, '通过望远镜观察时，每秒刷新 14 秒夜视。',
    trigger('star_lens', 'using_item', {'player': entity(periodic_tick=20)}, 'effect give @s night_vision 14 0 true'))
add('spyglass', 'range_marks', '测距', 'redstone', 1, '举镜时每秒沿视线逐格探测，显示 32 格内首次采到的非空气方块距离。',
    trigger('range_marks', 'using_item', {'player': entity(periodic_tick=20)},
            *[f'execute anchored eyes positioned ^ ^ ^{n} unless block ~ ~ ~ #minecraft:air '
              f'run return run title @s actionbar {{"text":"≈ {n} 格","color":"aqua"}}' for n in range(1, 33)],
            'title @s actionbar {"text":"超出 32 格","color":"gray"}'))
add('spyglass', 'scout_lens', '索敌', 'spectral_arrow', 1, '举镜时每秒在视线前方 4、12、20、28 格处标记半径 5 格的常见怪物。透过障碍也能发光 2 秒。',
    trigger('scout_lens', 'using_item', {'player': entity(periodic_tick=20)},
            *[f'execute anchored eyes positioned ^ ^ ^{n} run effect give {targets} glowing 2 0 true'
              for n in (4, 12, 20, 28)]))


# The Markdown guide uses the 26.3 zh_cn item names. The dialog uses vanilla translation keys.
materials = {
    'amethyst_shard': ('item', '紫水晶碎片'),
    'andesite': ('block', '安山岩'),
    'anvil': ('block', '铁砧'),
    'armadillo_scute': ('item', '犰狳鳞甲'),
    'arrow': ('item', '箭'),
    'bamboo': ('block', '竹子'),
    'bell': ('block', '钟'),
    'blaze_powder': ('item', '烈焰粉'),
    'blue_ice': ('block', '蓝冰'),
    'bone': ('item', '骨头'),
    'bone_meal': ('item', '骨粉'),
    'brain_coral': ('block', '脑纹珊瑚'),
    'breeze_rod': ('item', '旋风棒'),
    'brick': ('item', '红砖'),
    'bricks': ('block', '红砖块'),
    'cactus': ('block', '仙人掌'),
    'campfire': ('block', '营火'),
    'charcoal': ('item', '木炭'),
    'clay_ball': ('item', '黏土球'),
    'cobweb': ('block', '蜘蛛网'),
    'cod': ('item', '生鳕鱼'),
    'cooked_cod': ('item', '熟鳕鱼'),
    'copper_ingot': ('item', '铜锭'),
    'deepslate': ('block', '深板岩'),
    'diamond': ('item', '钻石'),
    'dirt': ('block', '泥土'),
    'dragon_breath': ('item', '龙息'),
    'echo_shard': ('item', '回响碎片'),
    'emerald': ('item', '绿宝石'),
    'end_stone': ('block', '末地石'),
    'ender_pearl': ('item', '末影珍珠'),
    'feather': ('item', '羽毛'),
    'fermented_spider_eye': ('item', '发酵蛛眼'),
    'fire_charge': ('item', '火焰弹'),
    'flint': ('item', '燧石'),
    'ghast_tear': ('item', '恶魂之泪'),
    'glistering_melon_slice': ('item', '闪烁的西瓜片'),
    'glow_berries': ('item', '发光浆果'),
    'glow_ink_sac': ('item', '荧光墨囊'),
    'glowstone_dust': ('item', '荧石粉'),
    'gold_ingot': ('item', '金锭'),
    'gold_nugget': ('item', '金粒'),
    'golden_apple': ('item', '金苹果'),
    'golden_carrot': ('item', '金胡萝卜'),
    'gunpowder': ('item', '火药'),
    'hanging_roots': ('block', '垂根'),
    'hay_block': ('block', '干草捆'),
    'heart_of_the_sea': ('item', '海洋之心'),
    'honeycomb': ('item', '蜜脾'),
    'ice': ('block', '冰'),
    'ink_sac': ('item', '墨囊'),
    'iron_block': ('block', '铁块'),
    'iron_chain': ('block', '铁链'),
    'iron_ingot': ('item', '铁锭'),
    'iron_nugget': ('item', '铁粒'),
    'kelp': ('block', '海带'),
    'ladder': ('block', '梯子'),
    'lapis_block': ('block', '青金石块'),
    'lapis_lazuli': ('item', '青金石'),
    'lead': ('item', '拴绳'),
    'leather': ('item', '皮革'),
    'lightning_rod': ('block', '避雷针'),
    'magma_block': ('block', '岩浆块'),
    'magma_cream': ('item', '岩浆膏'),
    'milk_bucket': ('item', '奶桶'),
    'mossy_cobblestone': ('block', '苔石'),
    'mud': ('block', '泥巴'),
    'nautilus_shell': ('item', '鹦鹉螺壳'),
    'nether_wart': ('item', '下界疣'),
    'note_block': ('block', '音符盒'),
    'oak_boat': ('item', '橡木船'),
    'oak_fence': ('block', '橡木栅栏'),
    'oak_leaves': ('block', '橡树树叶'),
    'oak_log': ('block', '橡木原木'),
    'oak_planks': ('block', '橡木木板'),
    'oak_sapling': ('block', '橡树树苗'),
    'oak_slab': ('block', '橡木台阶'),
    'obsidian': ('block', '黑曜石'),
    'packed_ice': ('block', '浮冰'),
    'phantom_membrane': ('item', '幻翼膜'),
    'pointed_dripstone': ('block', '滴水石锥'),
    'poisonous_potato': ('item', '毒马铃薯'),
    'poppy': ('block', '虞美人'),
    'prismarine': ('block', '海晶石'),
    'prismarine_crystals': ('item', '海晶砂粒'),
    'prismarine_shard': ('item', '海晶碎片'),
    'pufferfish': ('item', '河豚'),
    'pumpkin_seeds': ('item', '南瓜种子'),
    'rabbit_foot': ('item', '兔子脚'),
    'rabbit_hide': ('item', '兔子皮'),
    'raw_iron': ('item', '粗铁'),
    'redstone': ('item', '红石粉'),
    'saddle': ('item', '鞍'),
    'salmon': ('item', '生鲑鱼'),
    'sand': ('block', '沙子'),
    'scaffolding': ('block', '脚手架'),
    'sea_lantern': ('block', '海晶灯'),
    'sea_pickle': ('block', '海泡菜'),
    'seagrass': ('block', '海草'),
    'shulker_shell': ('item', '潜影壳'),
    'slime_ball': ('item', '黏液球'),
    'snowball': ('item', '雪球'),
    'soul_sand': ('block', '灵魂沙'),
    'spectral_arrow': ('item', '光灵箭'),
    'spider_eye': ('item', '蜘蛛眼'),
    'sponge': ('block', '海绵'),
    'stick': ('item', '木棍'),
    'stone_bricks': ('block', '石砖'),
    'string': ('item', '线'),
    'sugar': ('item', '糖'),
    'sunflower': ('block', '向日葵'),
    'sweet_berries': ('item', '甜浆果'),
    'torch': ('block', '火把'),
    'trial_key': ('item', '试炼钥匙'),
    'tripwire_hook': ('block', '绊线钩'),
    'vine': ('block', '藤蔓'),
    'water_bucket': ('item', '水桶'),
    'wheat': ('item', '小麦'),
    'wheat_seeds': ('item', '小麦种子'),
    'white_carpet': ('block', '白色地毯'),
    'white_wool': ('block', '白色羊毛'),
    'wind_charge': ('item', '风弹'),
    'wither_rose': ('block', '凋灵玫瑰'),
}


# Only new definitions need explicit exclusions. Vanilla tests both directions.
vanilla_exclusions = {
    '斧刃': (['sharpness', 'smite', 'bane_of_arthropods'], '与锋利、亡灵杀手、节肢杀手互斥。'),
    '步法': (['lunge'], '与突进互斥。'),
    '归返': (['loyalty', 'riptide'], '与忠诚、激流互斥。'),
}
throw_only = {'thunderhead', 'undertow', 'brine_brand', 'landfall'}


def recipe(entry):
    return {
        'type': mc('crafting_shaped'),
        'category': 'equipment',
        'group': team('books/' + entry.kind),
        'show_notification': False,
        'pattern': [' A ', 'LBL', ' C '],
        'key': {'A': mc(equipment[entry.kind].catalyst), 'L': mc('lapis_block'),
                'B': mc('book'), 'C': mc(entry.ingredient)},
        'result': {'id': mc('enchanted_book'), 'components': {mc('stored_enchantments'): {team(entry.name): 1}}},
    }


def material_text(name):
    prefix, label = materials[name]
    return {'translate': f'{prefix}.minecraft.{name}', 'fallback': label, 'color': 'gold'}


def message(*parts):
    return {'contents': {'text': '', 'extra': list(parts)}, 'width': 246}


play_guides = {
    'control': ('双人控场', ('suspension_bolt', 'sky_reaper'),
                '一人用悬矢弩箭让目标飘浮，队友在它落地前用斩空剑追击。单人也可换武器完成。'),
    'roads': ('修路赶路', ('trailblazer', 'wayfarer'),
              '手持拓径锹，在露空的草方块、泥土或砂土上潜行铺路。穿驿行靴走上土径即可加速。'),
    'farming': ('开荒种田', ('furrow', 'seed_drill', 'first_bloom'),
                '把三本书附在同一把锄上，副手拿小麦种子，在露空泥土上潜行。翻畦耕地、条播播种，春醒促进幼苗生长。'),
}


def play_guide(title, names, instructions):
    body = [typed('plain_message', **message(instructions)),
            typed('plain_message', **message('每本 I 级书各需普通书一本居中、左右各一块青金石块，四角留空。'))]
    for name in names:
        entry = entries[name]
        gear = equipment[entry.kind]
        body.append(typed('item', item={'id': mc('enchanted_book')}, description=message(
            entry.definition['description'], ' · ' + gear.label + '\n上格放 ', material_text(gear.catalyst),
            '，下格放 ', material_text(entry.ingredient), '。')))
    return typed('notice', title='玩法搭配 · ' + title, external_title=title, body=body,
                 action={'label': '返回附魔图鉴', 'action': typed('show_dialog', dialog=team('field_guide'))})


def page(kind, gear, items, lines):
    upper = materials[gear.catalyst][1]
    lines.extend(['', '### ' + gear.label, '', f'上格放**{upper}**。', '',
                  '| 附魔 | 最高 | 下格材料 | 互斥组 | 效果 | ID |', '| --- | --- | --- | --- | --- | --- |'])
    body = [typed('plain_message', **message('上格放 ', material_text(gear.catalyst), '，下格材料见各条。\n'
            '书居中，左右各一块青金石块，四角留空。\n同组只能选一种。'
            + ('用铁砧将书转移到装备。' if gear.book_only else '装备也可直接上附魔台。')))]
    for entry in items:
        highest = ROMAN[entry.definition['max_level']]
        label = entry.definition['description']
        material = entry.ingredient
        description = entry.text
        if entry.group in vanilla_exclusions and not entry.legacy:
            description += vanilla_exclusions[entry.group][1]
        if entry.name in throw_only:
            description += '与激流互斥。'
        group = entry.group if entry.group != '归返' else ''
        lines.append(f'| {entry.label} | {highest} | {materials[material][1]} | {group or "—"} | {description} | `{entry.name}` |')
        caption = [{**label, 'color': 'aqua', 'bold': True}, {'text': ' ' + highest, 'color': 'aqua'}]
        if group:
            caption.append({'text': '  [' + group + ']', 'color': 'light_purple'})
        caption.extend(['\n下格放 ', material_text(material), '\n' + description])
        body.append(typed('item', item={'id': mc(material)}, description=message(*caption)))
    return typed('notice', title='附魔图鉴 · ' + gear.label, external_title=f'{gear.label}  ({len(items)})',
                 body=body, action={'label': '返回装备目录', 'action': typed('show_dialog', dialog=team('field_guide'))})


def catalog():
    kinds = defaultdict(list)
    groups = defaultdict(list)
    for entry in entries.values():
        kinds[entry.kind].append(entry)
        if entry.group:
            groups[entry.kind, entry.group].append(entry.name)

    assert len(entries) == len(set(e.label for e in entries.values())) == 200
    assert len({(equipment[e.kind].catalyst, e.ingredient) for e in entries.values()}) == len(entries)
    recipes = []
    for entry in entries.values():
        if not entry.legacy:
            excluded = [team(n) for n in groups[entry.kind, entry.group] if n != entry.name]
            if entry.group in vanilla_exclusions:
                excluded += [mc(n) for n in vanilla_exclusions[entry.group][0]]
            if entry.name in throw_only:
                excluded.append(mc('riptide'))
            if excluded:
                entry.definition['exclusive_set'] = excluded
            output(TEAM / 'enchantment' / (entry.name + '.json'), entry.definition)
        output(TEAM / 'recipe/books' / (entry.name + '.json'), recipe(entry))
        recipes.append(team('books/' + entry.name))

    # One inventory listener, removed by vanilla after the first unlock.
    output(TEAM / 'advancement/field_books.json', {
        'criteria': {'lapis': {'trigger': mc('inventory_changed'),
                               'conditions': {'items': [{'items': mc('lapis_block')}]}}},
        'rewards': {'recipes': recipes},
    })
    output(DATA / 'minecraft/tags/enchantment/non_treasure.json',
           {'replace': False, 'values': [team(name) for name in entries]})
    output(DATA / 'minecraft/tags/dialog/quick_actions.json', {'values': [team('field_guide')]})
    output(TEAM / 'dialog/field_guide.json', typed('dialog_list',
           title='附魔图鉴 · 200 种', external_title='附魔图鉴', columns=2, button_width=136,
           body=[typed('plain_message', **message('选择玩法搭配，或按装备查看效果与配方。\n获得青金石块即可解锁工作台配方。'))],
           dialogs=[team('builds/' + name) for name in play_guides] + [team('guide/' + kind) for kind in equipment],
           exit_action={'label': {'translate': 'gui.done'}}))
    for name, (title, spells, instructions) in play_guides.items():
        output(TEAM / 'dialog/builds' / (name + '.json'), play_guide(title, spells, instructions))

    # Retain the hand-authored installation instructions above the catalog.
    intro, separator, _ = (ROOT / GUIDE).read_text('utf-8').partition('## 装备目录')
    assert separator
    lines = [intro + separator, '', ' · '.join(f'[{g.label}](#{g.label})' for g in equipment.values())]
    for kind, gear in equipment.items():
        output(TEAM / 'dialog/guide' / (kind + '.json'), page(kind, gear, kinds[kind], lines))
    output(GUIDE, '\n'.join(lines) + '\n')


def translations():
    for platform in ('fabric', 'forge', 'neoforge'):
        for locale in ('zh_cn', 'en_us'):
            path = Path(platform) / f'src/main/resources/assets/teamlifebind/lang/{locale}.json'
            lines = (ROOT / path).read_text(encoding='utf-8').splitlines(keepends=True)
            # Replace just this namespace at the front, retaining all unrelated formatting.
            previous = json.loads(''.join(lines))
            block = []
            for name, entry in entries.items():
                key = entry.definition['description']['translate']
                label = entry.label
                if locale == 'en_us':
                    label = previous[key] if entry.legacy else name.replace('_', ' ').title()
                block.append(f'  "{key}": {json.dumps(label, ensure_ascii=False)},\n')
            rest = [line for line in lines[1:] if not line.lstrip().startswith('"enchantment.teamlifebind.')]
            output(path, lines[0] + ''.join(block + rest))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    catalog()
    translations()
    changed = []
    for path, contents in files.items():
        target = ROOT / path
        if target.exists() and target.read_text(encoding='utf-8') == contents:
            continue
        changed.append(str(path))
        if not args.check:
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(contents.encode('utf-8'))
    if args.check and changed:
        raise SystemExit('Stale files:\n' + '\n'.join(changed))
    print(f'{len(entries)} enchantments, {len(equipment)} equipment categories, {len(changed)} changed files.')


if __name__ == '__main__':
    main()
