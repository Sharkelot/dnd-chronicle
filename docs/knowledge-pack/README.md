# D&D knowledge pack

`app/src/main/assets/knowledge/dnd-glossary-v1.json` is a versioned vocabulary pack (pack version 1.1.0) for note prompts and transcript review. It contains 508 mechanics, conditions, creature types, monsters, planes, spells, classes, items, and proper names. Proper names have no lore descriptions. Mechanics, conditions, creature types, planes, classes, items, and other rules vocabulary use checked-in original one-line definitions (`def_source: "original"`); spell and monster names remain bare vocabulary. Proper names use `source: "original"`.

The rules vocabulary is based on the official [System Reference Document 5.2](https://www.dndbeyond.com/srd), licensed under CC-BY-4.0. The exact source PDF URL, retrieval date, and SHA-256 are recorded in [SOURCE.md](SOURCE.md). To rebuild, install Poppler's `pdftotext` and run `python3 scripts/knowledge_pack/build.py`. The script downloads the official PDF into a temporary file, verifies the pinned hash, extracts text to select SRD terms, writes deterministic JSON, then runs `check_pack.py`. The PDF is not stored in the repository. `python3 scripts/knowledge_pack/check_pack.py app/src/main/assets/knowledge/dnd-glossary-v1.json` validates the schema, attribution, sources, definition lengths, proper-name descriptions, and image-asset rule.

Required attribution:

> This work includes material from the System Reference Document 5.2 (“SRD 5.2”) by Wizards of the Coast LLC, available at https://www.dndbeyond.com/srd. The SRD 5.2 is licensed under the Creative Commons Attribution 4.0 International License, available at https://creativecommons.org/licenses/by/4.0/legalcode.

The prompt digest emits `term: definition` for defined entries, prioritizing present conditions and mechanics, then other present terms, then general high-value mechanics and conditions. Bare spell and monster names are included when space allows. It is bounded to 15% of the notes input budget and shrinks when there is less room. Transcript correction is suggestion-only: the user chooses each replacement, and the original recognized transcript remains restorable after saving.

Proper nouns are included as bare functional vocabulary for speech recognition. Do not add copied setting lore, descriptions, or branded imagery. Each entry must cite `SRD 5.2` or `original`; proper-noun entries must remain bare or use a neutral name label.
