#!/usr/bin/env python3
"""Build the deterministic in-app glossary from curated SRD vocabulary."""
import hashlib
import json
import re
import subprocess
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFINITIONS = json.loads((ROOT / "shared/knowledge-pack/definitions.json").read_text())
SOURCE_URL = "https://media.dndbeyond.com/compendium-images/srd/5.2/SRD_CC_v5.2.pdf"
SOURCE_SHA256 = "cf18e1f88a360646940b6fada63fd1bd04c1c02581ca668a9115c2f4577bf8aa"
NOTICE = ('This work includes material from the System Reference Document 5.2 (“SRD 5.2”) by Wizards of the Coast '
          'LLC, available at https://www.dndbeyond.com/srd. The SRD 5.2 is licensed under the Creative Commons '
          'Attribution 4.0 International License, available at https://creativecommons.org/licenses/by/4.0/legalcode.')

# Each phrase below is vocabulary only; all definitions are original neutral summaries.
TERMS = {
    "mechanic": "ability check, action, advantage, area of effect, armor class, attack roll, attunement, bonus action, "
    "casting time, challenge rating, concentration, cover, critical hit, damage, damage roll, death saving throw, "
    "difficulty class, difficult terrain, encounter, equipment, exhaustion, experience points, fall damage, "
    "healing, hit dice, hit points, initiative, inspiration, long rest, movement, opportunity attack, passive check, "
    "proficiency, proficiency bonus, reaction, short rest, saving throw, skill check, speed, spell attack, spell slot, "
    "surprise, temporary hit points, travel pace, weapon mastery, wilderness exploration",
    "condition": "blinded, charmed, deafened, exhaustion, frightened, grappled, incapacitated, invisible, paralyzed, "
    "petrified, poisoned, prone, restrained, stunned, unconscious",
    "creature_type": "aberration, beast, celestial, construct, dragon, elemental, fey, fiend, giant, humanoid, "
    "monstrosity, ooze, plant, undead",
    "class": "barbarian, bard, cleric, druid, fighter, monk, paladin, ranger, rogue, sorcerer, warlock, wizard",
    "plane": "Astral Plane, Ethereal Plane, Feywild, Shadowfell, Elemental Plane of Air, Elemental Plane of Earth, "
    "Elemental Plane of Fire, Elemental Plane of Water, Material Plane, Outer Planes, Inner Planes, Nine Hells, "
    "Abyss, Limbo, Mechanus, Mount Celestia, Elysium, Arborea, Beastlands, Ysgard",
    "monster": "aboleth, angel, ankheg, animated armor, ant, ape, archmage, assassin, awakened shrub, "
    "awakened tree, axe beak, baboon, badger, balor, bandit, bandit captain, basilisk, bat, bear, beholder, "
    "berserker, black bear, black dragon, black pudding, blink dog, blood hawk, blue dragon, boar, bone devil, "
    "brass dragon, bronze dragon, brown bear, bugbear, bulette, camel, cat, centaur, chain devil, chimera, chuul, "
    "clay golem, cloaker, cockatrice, commoner, copper dragon, couatl, cultist, darkmantle, death knight, deva, "
    "dire wolf, djinni, doppelganger, draft horse, dracolich, dragon turtle, dretch, drider, drow, dryad, duergar, "
    "eagle, earth elemental, efreeti, elephant, ettin, fire elemental, flesh golem, flying snake, fog cloud, "
    "frost giant, gargoyle, gelatinous cube, ghast, ghost, ghoul, giant eagle, giant elk, giant fire beetle, "
    "giant frog, giant goat, giant hyena, giant lizard, giant octopus, giant owl, giant rat, giant scorpion, "
    "giant spider, giant toad, giant vulture, giant wasp, giant wolf spider, gibbering mouther, gladiator, "
    "gnoll, goat, goblin, goblin boss, goblin minion, golem, green dragon, griffon, grimlock, guard, guard captain, "
    "guardian naga, half-ogre, harpy, hawk, hell hound, hill giant, hippogriff, hobgoblin, hobgoblin captain, "
    "homunculus, horned devil, hunter shark, hydra, hyena, ice devil, imp, invisible stalker, iron golem, jackal, "
    "kenku, kobold, kraken, kuo-toa, lamia, lemure, lich, lion, lizardfolk, mage, magma mephit, mammoth, manticore, "
    "marilith, mastiff, medusa, merfolk, merrow, mimic, minotaur, modron, mule, mummy, mummy lord, nalfeshnee, "
    "night hag, nightmare, noble, ochre jelly, octopus, ogre, oni, orc, orc war chief, owl, owlbear, panther, "
    "pegasus, penguin, peryton, phase spider, pit fiend, planetar, plesiosaurus, polar bear, pony, priest, "
    "pseudodragon, purple worm, quasit, rakshasa, rat, raven, red dragon, reef shark, remorhaz, rhinoceros, "
    "riding horse, roc, rug of smothering, rust monster, saber-toothed tiger, salamander, satyr, scout, sea hag, "
    "shambling mound, shield guardian, skeleton, slaad, specter, sphinx, spy, sprite, spy, steam mephit, stirge, "
    "stone giant, stone golem, storm giant, succubus, swarm, tarrasque, thri-kreen, tiger, treant, tribal warrior, "
    "troll, troll limb, umber hulk, unicorn, vampire, vampire familiar, vrock, warhorse, water elemental, werebear, "
    "wereboar, wererat, weretiger, werewolf, white dragon, wight, will-o-wisp, winter wolf, wolf, worg, wraith, "
    "wyvern, xorn, young dragon, zombie",
    "spell": "aid, alarm, animal friendship, animal messenger, animal shapes, animate dead, animate objects, "
    "antilife shell, antimagic field, arcane eye, arcane gate, arcane lock, arcane sword, divine smite, "
    "astral projection, augury, awaken, bane, banishment, barkskin, beacon of hope, bestow curse, black tentacles, "
    "blade barrier, bless, blight, blindness deafness, blur, brand, burning hands, call lightning, calm emotions, "
    "chain lightning, charm person, charm monster, chromatic orb, circle of death, clairvoyance, clone, cloudkill, "
    "color spray, command, commune, commune with nature, cone of cold, confusion, conjure animals, conjure celestial, "
    "conjure elemental, conjure fey, conjure minor elementals, conjure woodland beings, contact other plane, "
    "contagion, continual flame, control water, control weather, counterspell, create food and water, create undead, "
    "creation, cure wounds, dancing lights, darkness, darkvision, daylight, demiplane, detect evil and good, "
    "detect magic, detect poison and disease, detect thoughts, dimension door, disguise self, disintegrate, "
    "dispel evil and good, dispel magic, divination, divine favor, dominate beast, dominate monster, dominate person, "
    "dream, earthquake, elementalism, enhance ability, enlarge reduce, ensnaring strike, enthrall, etherealness, "
    "expeditious retreat, fabricate, faerie fire, false life, fear, feather fall, feeblemind, find familiar, "
    "find steed, find the path, find traps, finger of death, fire bolt, fire shield, fire storm, fireball, "
    "flame strike, flaming sphere, flesh to stone, fly, fog cloud, forbiddance, forcecage, foresight, freedom of movement, "
    "friends, gaseous form, gate, geas, gentle repose, giant insect, glibness, globe of invulnerability, glyph of warding, "
    "goodberry, grease, greater invisibility, greater restoration, guardian of faith, guards and wards, guidance, "
    "guiding bolt, gust of wind, hallow, hallucinatory terrain, harm, haste, heal, healing word, heroes feast, "
    "heroism, hideous laughter, hold monster, hold person, holy aura, hunters mark, hypnotic pattern, ice knife, "
    "identify, illusory script, immolation, imprisonment, incendiary cloud, inflict wounds, insect plague, "
    "invisibility, irresistible dance, jump, knock, legend lore, lesser restoration, levitate, light, lightning bolt, "
    "locate animals or plants, locate creature, locate object, longstrider, mage armor, mage hand, magic circle, "
    "magic missile, magic mouth, magic weapon, major image, mass cure wounds, mass healing word, mass suggestion, "
    "maze, meld into stone, mending, message, meteor swarm, mind blank, mind spike, minor illusion, mirage arcane, "
    "mirror image, mislead, modify memory, moonbeam, move earth, nondetection, pass without trace, passwall, "
    "phantasmal force, phantasmal killer, planeshift, plant growth, poison spray, polymorph, power word heal, "
    "power word kill, power word stun, prayer of healing, prestidigitation, prismatic spray, protection from energy, "
    "protection from evil and good, raise dead, ray of enfeeblement, ray of frost, ray of sickness, regenerate, "
    "reincarnate, remove curse, resistance, reverse gravity, revivify, sacred flame, sanctuary, scorching ray, "
    "searing smite, see invisibility, seeming, sending, shatter, shield, shocking grasp, silence, silent image, "
    "simulacrum, sleep, sleet storm, slow, spare the dying, speak with animals, speak with dead, speak with plants, "
    "spider climb, spike growth, spirit guardians, spiritual weapon, stinking cloud, stone shape, stoneskin, "
    "storm of vengeance, suggestion, summon celestial, summon construct, summon dragon, summon elemental, "
    "summon fey, summon fiend, sunbeam, sunburst, telekinesis, teleport, teleportation circle, thaumaturgy, "
    "thunderwave, time stop, tongues, true polymorph, true seeing, true strike, tsunami, wall of fire, wall of force, "
    "wall of ice, wall of stone, wall of thorns, warding bond, water breathing, water walk, web, weird, wind walk, "
    "wind wall, wish, word of recall, wrathful smite",
    "item": "bag of holding, bead of nourishment, cloak of invisibility, elixir of health, energy bow, "
    "gloves of thievery, hat of many spells, potion of healing, potion of invulnerability, potion of longevity, "
    "potion of vitality, quarterstaff of the acrobat, rod of resurrection, sending stones, sentinel shield, "
    "shield of the cavalier, thunderous greatclub, deck of many things, orb of dragonkind, longsword, shortbow, "
    "crossbow, shield, spell scroll, healing potion, magic item, holy symbol, arcane focus, druidic focus",
    "other": "ability score, alignment, ammunition, armor, armor proficiency, campaign, cantrip, character, "
    "character sheet, class feature, component, creature, currency, damage type, difficult terrain, dungeon, "
    "encumbrance, feat, finesse, game master, grapple, hiding, level, light armor, long jump, melee attack, "
    "monster stat block, mount, nonplayer character, npc, opportunity attack, player character, ranged attack, "
    "ritual, round, spellcasting, species, stealth, target, tool proficiency, turn, vision, weapon",
}
CATEGORY_LIMITS = {"spell": 160, "monster": 110}
ALIASES = {
    "initiative": ["init"], "armor class": ["AC"], "hit points": ["HP"],
    "game master": ["DM"], "nonplayer character": ["NPC"],
}

PROPER = {
    "deity": "Ao, Asmodeus, Bahamut, Bane, Corellon, Cyric, Eilistraee, Gruumsh, Istus, Kelemvor, Lolth, Loviatar, "
    "Mielikki, Mystra, Oghma, Pelor, Raven Queen, Sehanine, Shar, Silvanus, Sune, Talos, Tiamat, Tyr, Vecna, "
    "Waukeen, Yondalla, Moradin, Garl Glittergold, Yeenoghu",
    "character": "Acererak, Artemis Entreri, Drizzt Do'Urden, Elminster, Jarlaxle, Mordenkainen, Raistlin, "
    "Strahd von Zarovich, Volo, Xanathar, Zariel, Orcus, Tasha, Karsus, Vlaakith",
    "place": "Baldur's Gate, Candlekeep, Neverwinter, Waterdeep, Luskan, Silverymoon, Icewind Dale, Myth Drannor, "
    "Calimshan, Cormyr, Thay, Underdark, Toril, Faerun, Chult, Eberron, Greyhawk, Ravenloft, Krynn, Sigil, "
    "Mount Waterdeep, Sword Coast, Phandalin, Icewind Dale, Barovia, Shadowdale, Menzoberranzan, Athkatla",
    "faction": "Harpers, Zhentarim, Emerald Enclave, Lords' Alliance, Order of the Gauntlet, Red Wizards, "
    "Flaming Fist, Xanathar's Guild, Cult of the Dragon, Knights of Solamnia, House Cannith, House Deneith, "
    "House Jorasco, House Kundarak, House Lyrandar, House Medani, House Orien, House Phiarlan, House Sivis, "
    "House Tharashk, House Thuranni, House Vadalis",
    "setting": "Forgotten Realms, Dragonlance, Eberron, Greyhawk, Dark Sun, Planescape, Spelljammer, Mystara",
}


def entries(source_text):
    source = re.sub(r"[^a-z0-9]", "", source_text.casefold())
    result = []
    for category, text in TERMS.items():
        terms = list(dict.fromkeys(x.strip() for x in text.split(",")))
        for term in terms[:CATEGORY_LIMITS.get(category, len(terms))]:
            normalized = re.sub(r"[^a-z0-9]", "", term.casefold())
            if term and normalized in source:
                short_def = DEFINITIONS.get(term, "")
                if category in {"mechanic", "condition", "creature_type", "plane", "class", "item", "other"} and not short_def:
                    raise ValueError(f"Missing curated definition for {term!r}")
                result.append({"term": term, "aliases": ALIASES.get(term.casefold(), []), "category": category, "subtype": None,
                               "short_def": short_def, "source": "SRD 5.2",
                               **({"def_source": "original"} if short_def else {})})
    for subtype, text in PROPER.items():
        for term in dict.fromkeys(x.strip() for x in text.split(",")):
            if term:
                result.append({"term": term, "aliases": [], "category": "proper_noun", "subtype": subtype,
                               "short_def": "", "source": "original"})
    unique = {}
    for item in result:
        key = item["term"].casefold()
        if key not in unique or item["category"] == "proper_noun":
            unique[key] = item
    result = sorted(unique.values(), key=lambda item: item["term"].casefold())
    if len(result) < 300:
        raise ValueError(f"SRD vocabulary unexpectedly small: {len(result)}")
    return result


def main():
    with tempfile.NamedTemporaryFile(suffix=".pdf") as source:
        urllib.request.urlretrieve(SOURCE_URL, source.name)
        digest = hashlib.sha256(Path(source.name).read_bytes()).hexdigest()
        if digest != SOURCE_SHA256:
            raise SystemExit(f"SRD SHA-256 mismatch: {digest}")
        with tempfile.NamedTemporaryFile(suffix=".txt") as text:
            subprocess.run(["pdftotext", "-layout", source.name, text.name], check=True)
            source_text = Path(text.name).read_text(errors="replace")
    vocabulary = entries(source_text)
    output = ROOT / "shared/knowledge-pack/dnd-glossary-v1.json"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps({"pack_version": "1.1.0", "license_notice": NOTICE,
                                  "entries": vocabulary}, ensure_ascii=False, indent=2) + "\n")
    subprocess.run(["python3", str(ROOT / "scripts/knowledge_pack/check_pack.py"), str(output)], check=True)
    subprocess.run([str(ROOT / "scripts/sync_knowledge_pack.sh")], check=True)
    print(f"Wrote {output} ({len(vocabulary)} entries)")


if __name__ == "__main__":
    main()
