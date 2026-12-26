# Plester Cerita ("Plaster Story")

by Rustiverse — official repository: https://github.com/whyudontteachme/plester-cerita

[English](#english) | [Bahasa Indonesia](#bahasa-indonesia)

## English

A skill for making vertical 3D chibi comedy animation shorts in the Kang
Nasir style: one warm room, characters built from a single rounded-box
template with a white cross plaster (bandage) and blush, an eye-level medium
close-up camera that is always moving slowly, tight hard-cut dialogue,
highlighted capital-letter subtitles, and a "TAMAT" (THE END) end card.

The result is a vertical 9:16 video of about 20–75 seconds: an instant hook
in the first second, a pattern repeated two to three times, escalation, a
twist, a held punchline, then a black "TAMAT" (THE END) end card with a call
to tag a friend. The comedy is relatable and comes from dialogue and
expressions.

![Plester Cerita example frames](examples/example-frames.jpg)

*Real Plester Cerita output: hook, resigned reaction, and the "TAMAT" end card from the original short "Janji Bangun Pagi". See [`examples/`](examples/) for the key frames.*

### The formula

1. Instant hook, no intro.
2. A repeated statement–reaction pattern, growing bigger each time.
3. Escalation from the supporting characters.
4. A twist that reverses the opening situation.
5. Punchline hold.
6. "TAMAT" (THE END) end card + a tag/comment call.

The visual style is one package: the character template, the warm room, the
camera, the subtitles, and the structure above. Taking only the formula with
characters from another style is not this style.

### Contents

| File | Purpose |
| --- | --- |
| `SKILL.md` | Main skill instructions |
| `skill.yaml` | Skill metadata |
| `references/style-breakdown.md` | Full breakdown of the style's 10 aspects |
| `references/character-style.md` | Measurable character specification + pass/fail checklist |
| `references/character-customization.md` | Guide to making your own cast |
| `references/production-checklist.md` | Production and verification checklist |
| `examples/` | Real example frames and playable MP4 |

### Installing the skill in Muse

Clone the official repository, then copy the skill folder into the custom
skills directory:

```bash
git clone https://github.com/whyudontteachme/plester-cerita.git
cp -r plester-cerita/plester_cerita ~/workspace/custom-skills/
```

Or download the ZIP from the official repository
(https://github.com/whyudontteachme/plester-cerita), extract it,
then copy the extracted `plester_cerita/` folder into
`~/workspace/custom-skills/` the same way. The skill becomes active
automatically (`include_in_prompt: true` in `skill.yaml`).

### Usage

Example prompts (English):

> Make a Plester Cerita style video about a kid who promises to wake up at five.

> Use the Plester Cerita style, with a boarding-house tenant and landlady cast,
> in a story about the electricity bill. Make the character sheet first for
> me to review.

Example prompts (Bahasa Indonesia):

> Bikin video style Plester Cerita tentang anak yang janji bangun jam lima.

> Pakai style Plester Cerita, cast anak kos dan ibu kos, cerita soal tagihan
> listrik. Bikin character sheet-nya dulu buat aku review.

Workflow: story and pattern → cast following the character specification →
character sheet checked against the checklist → render one warm room →
hard-cut editing + subtitles → verify key frames and the end card.

### Character customization

What this skill locks is the style, not the characters. You are free to
create your own cast as long as it is drawn following the template.

| Free to change | Locked by the style |
| --- | --- |
| Name, age, role/occupation | Proportions of 2.1–2.5× head height, rounded-box head |
| Costume color, accessories (hijab, peci, glasses, sprout) | White cross plaster (bandage) + blush on every character |
| Room theme, theme marker, props | Fingerless capsule hands and feet |
| Story, dialogue, your own recurring cast | One warm room, eye-level camera moving slowly |
| Number of supporting characters (standard: two) | Hard cuts, capital-letter subtitles + speaker name, "TAMAT" (THE END) end card |

The full guide is in `references/character-customization.md`.

### Notes

- This skill is a style, storytelling, and editing playbook; it is
  renderer-agnostic and does not require any particular engine.
- This package includes no character assets or reference videos; users create
  their own characters following the specification.
- Repository structure: the official repository
  (https://github.com/whyudontteachme/plester-cerita) holds the
  `plester_cerita/` skill folder, with this README inside it.

### License

[Choose a license before publishing]

---

## Bahasa Indonesia

oleh Rustiverse — repo resmi: https://github.com/whyudontteachme/plester-cerita

Skill untuk membuat short animasi komedi vertikal 3D chibi bergaya Kang
Nasir: satu ruangan hangat, karakter satu template kotak membulat
berplester silang putih dan blush, kamera eye-level medium close-up yang
selalu bergerak pelan, hard cut dialog rapat, subtitle kapital berhighlight,
dan end card TAMAT. Hasilnya video vertikal 9:16 sekitar 20–75 detik: hook
langsung di detik pertama, pola berulang dua sampai tiga kali, eskalasi,
twist, punchline yang ditahan, lalu end card hitam TAMAT dengan ajakan tag
teman. Komedinya relatable dan datang dari dialog serta ekspresi.

### Cara install di Muse

Clone repo resminya, lalu salin folder skill ke direktori custom skills:

```bash
git clone https://github.com/whyudontteachme/plester-cerita.git
cp -r plester-cerita/plester_cerita ~/workspace/custom-skills/
```

Atau unduh ZIP dari repo resmi
(https://github.com/whyudontteachme/plester-cerita), ekstrak, lalu
salin folder `plester_cerita/` hasil ekstrak ke
`~/workspace/custom-skills/` dengan cara yang sama. Skill aktif otomatis
(`include_in_prompt: true` di `skill.yaml`).

### Cara pakai

Contoh prompt:

> Bikin video style Plester Cerita tentang anak yang janji bangun jam lima.

> Pakai style Plester Cerita, cast anak kos dan ibu kos, cerita soal tagihan
> listrik. Bikin character sheet-nya dulu buat aku review.

Alur kerja: cerita dan pola → cast mengikuti spesifikasi karakter →
character sheet diperiksa checklist → render satu ruangan hangat →
editing hard cut + subtitle → verifikasi frame kunci dan end card.
Bedah style lengkap ada di `references/style-breakdown.md`, spesifikasi
karakter terukur di `references/character-style.md`, dan checklist produksi
di `references/production-checklist.md`.

### Kustomisasi karakter: bebas vs dikunci

Yang dikunci skill ini adalah style-nya, bukan tokohnya. Kamu bebas
membuat cast sendiri asal digambar mengikuti template.

| Bebas diubah | Dikunci style |
| --- | --- |
| Nama, usia, peran/pekerjaan | Proporsi 2,1–2,5× kepala, kepala kotak membulat |
| Warna kostum, aksesoris (hijab, peci, kacamata, tunas) | Plester silang putih + blush di semua karakter |
| Tema ruangan, penanda tema, properti | Tangan-kaki kapsul tanpa jari |
| Cerita, dialog, cast tetap milikmu | Satu ruangan hangat, kamera eye-level bergerak pelan |
| Jumlah pendukung (standar dua) | Hard cut, subtitle kapital + nama pembicara, end card TAMAT |

Panduan lengkapnya di `references/character-customization.md`.

### Lisensi

[Pilih lisensi sebelum publikasi]
