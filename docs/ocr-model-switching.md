# OCR model switching: `eslav` vs `cj`

This note explains how the two OCR models this app ships relate to each other, why the
app cannot simply "switch between `eslav` and `cj`" without downloading something, and
what automatic selection would require. It is an explanation only; nothing here is
implemented.

## What the two models actually are

Both are **PP-OCRv5 mobile recognition** models, i.e. the text-line recogniser half of
PaddleOCR. The detector is shared (`paddleocr/det/inference.onnx`), so only the
recognition head differs:

| | `eslav` (bundled) | `cj` / `zh_en` (downloadable) |
| --- | --- | --- |
| File | `assets/paddleocr/rec/inference.onnx`, 7.9 MB | PaddlePaddle `PP-OCRv5_mobile_rec_onnx`, 16.5 MB |
| Dictionary | `inference.yml` (5.1 KB) | `inference.yml` (148 KB) |
| Scripts | Cyrillic + Latin: Russian, Ukrainian, Belarusian, English | Simplified/Traditional Chinese + Latin (English) |
| Called | `OcrLanguageCatalog.bundledPack` | catalog id `zh_en`, display name "Chinese & English" |

They are **two separate recognisers with different output dictionaries**, not two modes
of one model:

* The recogniser maps image features to indices in its `inference.yml` character list.
  `eslav`'s list has no CJK characters at all; `zh_en`'s list has no Cyrillic. Feed a
  Chinese line to `eslav` and it emits Latin/Cyrillic look-alikes or nothing; feed a
  Russian line to `zh_en` and it emits Latin look-alikes.
* `zh_en` is roughly twice the size because a Chinese dictionary needs thousands of
  glyph classes (and the CTC head is wider), not because it is a bigger network.
* Consequently, "switching" means **loading a different ONNX session and a different
  dictionary**, and only one of them is inside the APK.

## What the app does today

`OcrLanguageManager` keeps exactly one active pack
(`activePackId`/`activePack` as `StateFlow`s, persisted as `KEY_ACTIVE_PACK_ID`).
`OcrWorkerService.ensureEngine(packId)` loads the pack's ONNX file on first use and
releases the previous engine when the pack id changes, so switching costs one model load
(and the OCR process is a separate `:ocr` process, so the memory is released by tearing
down the session, not by reclaiming heap in the UI process).

The bundled pack is `eslav`, so a fresh install is Cyrillic/Latin only. `zh_en`, `latin`,
`korean` and `devanagari` are in `OcrLanguageCatalog.downloadablePacks` and are fetched
into app storage on request, with pinned commit SHAs and SHA-256 checks.

## Why automatic selection is not a settings toggle

Picking the right recogniser before recognition requires knowing the script, which is
the classic chicken-and-egg problem:

1. **No overlapping vocabulary.** Cross-script confidence scores are not comparable:
   `eslav` is confidently wrong on Chinese text, and `zh_en` is confidently wrong on
   Russian, so "run both and take the higher mean score" does not work.
2. **A classifier is needed.** PaddleOCR ships a script classifier (PULC, a small
   classification model) for exactly this step; without it the options are:
   * a cheap heuristic on the detector's crops (aspect ratio, stroke density,
     connected-component statistics) to guess CJK vs Cyrillic vs Latin before the
     recogniser runs;
   * the platform text recogniser / ML Kit language identification on a first pass,
     which reintroduces the Play-Services dependency this fork deliberately avoids;
   * running a *latin*-only recogniser first, because both `eslav` and `zh_en` include
     Latin, and using its score as a sanity check on the other two.
3. **Two models in memory.** Keeping `eslav` and `zh_en` loaded simultaneously costs
   ~40 MB of resident model memory plus two ONNX sessions in the `:ocr` process; loading
   on demand costs a visible delay (hundreds of ms to a second) on the first line of the
   new script.

## How upstream solves it

Upstream AKS-Labs' `OCR-translation` module ships one model per script
(`cj_PP-OCRv5`, `korean`, `latin`, `arabic`, `cyrillic`, `devanagari`, `el`, `ta`, `te`,
`th`, plus a v6 variant), a PULC script classifier, and `OcrLanguagePreferences` with
three explicit states: **empty = auto (classifier decides)**, **one = forced pack**,
**many = whitelist** (classifier restricted to that set). That is the design worth
copying if automatic detection is ever implemented here: a classifier plus a *list* of
allowed packs, not a binary `eslav`/`cj` switch.

## If this is implemented later, the smallest workable shape

1. Add the PULC classifier (or a heuristic on detection crops) as an optional
   pre-recognition step, enabled only when more than one pack is installed.
2. Replace the single `activePackId` with `forcedPackId: String?` + `enabledPackIds: Set<String>`,
   mirroring upstream's empty/one/many semantics, and keep the current single-pack
   behaviour as the default.
3. Keep `ensureEngine` as the single point that swaps sessions; add a tiny cache for two
   hot packs so mixed-script screens do not thrash.
4. Surface the choice in `OcrSettingsScreen` as "Automatic (detect script)" on top of the
   existing pack list, and never download anything implicitly.
