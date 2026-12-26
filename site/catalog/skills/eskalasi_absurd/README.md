# Eskalasi Absurd (Absurd Escalation)

by Rustiverse — official repository: https://github.com/whyudontteachme/eskalasi-absurd

[English](#english) | [Bahasa Indonesia](#bahasa-indonesia)

![Eskalasi Absurd example video frames](examples/example-frames.jpg)

*Real output of this skill: key frames from a finished 54-second example story, "Yang Ditunjuk, Masuk Keranjang" (Whatever You Point At Goes in the Basket), plus the character and expression sheets in [`examples/`](examples/).*

## English

A skill for making **vertical absurd-escalation comedy animated shorts**: one
simple literal rule — for example "whatever you touch gets counted" — applied
consistently with no exceptions, its consequences growing in a staircase from
a small object up to a cosmic scale, then closed with a punchline that pulls
the audience into the rule. The end result is a vertical 9:16 (1080×1920)
video of around 45–75 seconds, told by a narrator, with consequence labels,
repeated visual transformations, and one deadpan supporting character who
enforces the rule without emotion.

This skill is a style, storytelling, and editing playbook. It is
renderer-agnostic: any animation pipeline or renderer can execute it. This
package includes no character assets or reference videos — users create their
own characters following the style specification inside.

### The formula in short

1. **Rule hook** — the rule is shown large and readable inside the story
   world.
2. **Consequence first, cause later** — show the most absurd consequence,
   then a time-labeled flashback.
3. **Staircase escalation** — 7–10 stages, each stage one step more insane:
   small object → room → building → planet → celestial body → main character.
4. **Gesture twist** — one small human gesture triggers the biggest stage.
5. **Absurd total** — a pile/receipt/number adds up all the consequences.
6. **Audience punchline** — the audience's screen/phone joins the rule.
7. **Full-frame visual ending** — one iconic image filling the screen.

### Package contents

| File | Purpose |
|---|---|
| `SKILL.md` | Main instructions: story formula, ladder, background, lighting/outline, characters and their customization, camera, motion/transformation, transitions, visual effects, audio, verification |
| `skill.yaml` | Skill metadata (name, title, description, category) |
| `references/character-style.md` | Measurable character style specification (proportions, face, fingers, costume, outline, prohibitions) + pass/fail checklist |
| `references/character-customization.md` | Guide to creating your own cast: what is free vs. what is locked, steps, example casts |
| `references/style-breakdown.md` | Full breakdown of the style's 10 aspects: background, lighting, characters, camera, motion, transitions, visual effects, animation detail, editing smoothness, formula |
| `references/escalation-ladder.md` | Guide to choosing a rule and building the escalation ladder, plus an original example |
| `references/production-checklist.md` | Script, visual, camera/editing, and audio checklists, plus final verification |
| `examples/` | Key frames from a finished example story, character sheet, and expression sheet |

### Installing the skill in Muse

Clone the official repository, then copy the skill folder into the custom
skills directory:

```bash
git clone https://github.com/whyudontteachme/eskalasi-absurd.git
cp -r eskalasi-absurd/eskalasi_absurd ~/workspace/custom-skills/
```

Or download the ZIP from the official repository
(https://github.com/whyudontteachme/eskalasi-absurd), extract it, then copy
the extracted `eskalasi_absurd/` folder into `~/workspace/custom-skills/`
the same way.

The skill is registered with `include_in_prompt: true` in `skill.yaml`, so
once installed it is active and can be invoked by mentioning its name.

### Usage

Example prompts (English):

> Make a video with Eskalasi Absurd about a coffee stall with the rule
> "whatever menu item you name gets made immediately", around 60 seconds.

> Use the Eskalasi Absurd skill, invent an absurd rule for boarding-house
> tenants and build the escalation ladder first before rendering.

Example prompts (Bahasa Indonesia):

> Bikin video pakai Eskalasi Absurd tentang warung kopi dengan aturan
> "yang disebut menunya, langsung dibuatkan", durasi sekitar 60 detik.

> Pakai skill Eskalasi Absurd, buatkan aturan absurd untuk anak kos dan
> susun tangga eskalasinya dulu sebelum render.

Recommended workflow:

1. Decide the **rule**: one literal sentence with no exceptions.
2. Build a 7–10 stage **escalation ladder** following
   `references/escalation-ladder.md`; lock the narration script before
   production.
3. Make a **character sheet** for your cast following
   `references/character-style.md` and
   `references/character-customization.md`.
4. **Verify** the sheet against the pass/fail checklist. A fail means fixing
   it first — do not render the video.
5. **Render** following the camera, label, transformation, subtitle, and audio
   guidance in `SKILL.md`, then check the final result with
   `references/production-checklist.md`.

### Character customization

This skill locks the style, not the characters. You are free to create your
own cast — names, jobs, costumes, hair/hijab, skin tones, even a fixed cast
appearing in every episode — as long as the characters are drawn following
its style specification.

| Free to change | Locked by the style |
|---|---|
| Name, age, character background | Proportions of 3.0–3.4× head height, legs longest |
| Job and role | Oval head wider than the shoulders, short neck |
| Costume (role detail stays readable) | Small face in the center of the head, clean cheeks with no marks |
| Hair, hijab, glasses, accessories | Hands with readable fingers |
| Each character's skin tone (cast stays varied) | Thin dark outline on the silhouette and limbs |
| Number of supporting characters, location, story rule | Red price tag consequence label, growing with the value |
| Your own fixed cast across episodes | Brown wrapping paper with red rubber bands as the transformation asset |
|  | The ladder formula and comedy roles (main character with an expression arc, deadpan supporting character) |

A step-by-step guide and example casts are in
`references/character-customization.md`. Changing a character's identity is
expected; changing the proportions, outline, or label means leaving this
style.

### Repository structure

The official repository is
https://github.com/whyudontteachme/eskalasi-absurd. The skill folder sits
inside it so it is easy for users to copy:

```text
eskalasi-absurd/
├── README.md
├── SKILL.md
├── skill.yaml
└── references/
    ├── character-style.md
    ├── character-customization.md
    ├── style-breakdown.md
    ├── escalation-ladder.md
    └── production-checklist.md
```

### Notes

- This playbook is renderer-agnostic and includes no character assets, video
  assets, or reference material of any kind. All characters and stories are
  created by users themselves following the specification in the package.
- The proportion numbers are approximate ratios with a ±10% tolerance; what
  is mandatory is the impression and the checklist, not exact millimeters.

### License

[Choose a license before publishing]

---

## Bahasa Indonesia

oleh Rustiverse — repo resmi: https://github.com/whyudontteachme/eskalasi-absurd

Skill untuk membuat **short animasi vertikal komedi eskalasi absurd**: satu
aturan harfiah sederhana — misalnya "yang disentuh, dihitung" — diterapkan
konsisten tanpa pengecualian, akibatnya membesar bertangga dari benda kecil
sampai skala kosmik, lalu ditutup punchline yang menarik penonton masuk ke
dalam aturan. Hasil akhirnya video vertikal 9:16 (1080×1920) sekitar 45–75
detik, dibacakan narator, dengan label akibat tag merah, transformasi visual
berulang (kertas cokelat karet merah), dan satu pendukung berwajah datar yang
menjalankan aturan tanpa emosi. Playbook ini renderer-agnostik dan tidak
menyertakan aset karakter atau video referensi — pengguna membuat tokohnya
sendiri mengikuti spesifikasi style di dalamnya.

Formulanya: hook aturan (papan aturan terbaca di dunia cerita) → akibat dulu,
sebab belakangan (flashback berlabel waktu) → eskalasi bertangga 7–10 tahap
→ twist gestur kecil → totalan absurd → punchline penonton → penutup visual
penuh layar.

### Cara install

Clone repo resminya, lalu salin folder skill ke direktori custom skills:

```bash
git clone https://github.com/whyudontteachme/eskalasi-absurd.git
cp -r eskalasi-absurd/eskalasi_absurd ~/workspace/custom-skills/
```

Atau unduh ZIP dari repo resmi
(https://github.com/whyudontteachme/eskalasi-absurd), ekstrak, lalu salin
folder `eskalasi_absurd/` hasil ekstrak ke `~/workspace/custom-skills/`
dengan cara yang sama. Skill terdaftar
dengan `include_in_prompt: true` di `skill.yaml`, jadi setelah terpasang ia
aktif dan bisa dipanggil dengan menyebut namanya.

### Cara pakai

Contoh prompt:

> Bikin video pakai Eskalasi Absurd tentang warung kopi dengan aturan
> "yang disebut menunya, langsung dibuatkan", durasi sekitar 60 detik.

> Pakai skill Eskalasi Absurd, buatkan aturan absurd untuk anak kos dan
> susun tangga eskalasinya dulu sebelum render.

Alur kerja yang disarankan: tentukan aturan satu kalimat yang harfiah dan
tanpa pengecualian; susun tangga eskalasi 7–10 tahap mengikuti
`references/escalation-ladder.md` dan kunci naskah narasi; buat character
sheet mengikuti `references/character-style.md` dan
`references/character-customization.md`; verifikasi sheet terhadap checklist
lulus/gagal (gagal berarti perbaiki dulu, jangan render video); lalu render
mengikuti `SKILL.md` dan periksa hasil akhir dengan
`references/production-checklist.md`.

### Kustomisasi karakter

Skill ini mengunci style, bukan tokohnya. Kamu bebas membuat cast sendiri —
nama, pekerjaan, kostum, rambut/hijab, warna kulit, bahkan cast tetap yang
muncul di semua episode — selama tokoh digambar mengikuti spesifikasi
style-nya.

| Bebas diubah | Dikunci style |
|---|---|
| Nama, usia, latar belakang tokoh | Proporsi 3,0–3,4× tinggi kepala, kaki terpanjang |
| Pekerjaan dan peran | Kepala oval lebih lebar dari bahu, leher pendek |
| Kostum (detail peran tetap terbaca) | Wajah kecil di tengah kepala, pipi bersih tanpa tanda |
| Rambut, hijab, kacamata, aksesori | Tangan berjari terbaca |
| Warna kulit tiap tokoh (cast tetap beragam) | Outline gelap tipis di siluet dan anggota badan |
| Jumlah pendukung, lokasi, aturan cerita | Label akibat tag merah, membesar mengikuti nilai |
| Cast tetap milikmu antar episode | Kertas cokelat karet merah sebagai aset transformasi |
|  | Formula tangga dan peran komedi (utama berarc ekspresi, pendukung datar) |

Panduan langkah demi langkah dan contoh cast ada di
`references/character-customization.md`. Mengganti identitas tokoh itu
diharapkan; mengganti proporsi, outline, atau label berarti keluar dari
style ini.

### Lisensi

[Pilih lisensi sebelum publikasi]
