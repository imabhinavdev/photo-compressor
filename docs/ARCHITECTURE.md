# Photo Compressor — architecture and implementation decisions

This is the shared design for the app specified in `PROJECT.md` (the product spec; it is the source of
truth for behaviour). This document records how we implement it. Code lives in one Gradle module `:app`,
package `app.photocompressor`, Kotlin + Jetpack Compose, minSdk 29, targetSdk/compileSdk 36,
AGP 9.2.1 (built-in Kotlin; do NOT apply `org.jetbrains.kotlin.android`), Kotlin 2.2.21, Gradle 9.4.1.

## Ground rules

- **Offline, private.** No INTERNET permission (the manifest removes it), no analytics, no network code, no
  accounts/ads. Never add a dependency that needs the network.
- **Contracts are fixed.** These files define the cross-module API and must not change shape:
  `model/*.kt`, `engine/EngineApi.kt`, `storage/StorageApi.kt`, `jobs/JobsApi.kt`, `settings/SettingsApi.kt`
  (interfaces/data types; the `DataStoreSettingsRepository` body is filled by its owner),
  `ui/components/SharedComponents.kt` (signatures), `AppGraph.kt`, `PhotoCompressorApp.kt`,
  `AndroidManifest.xml`, Gradle files. Stub classes (`TODO()` bodies) mark what each module implements; keep
  their names/constructors. If a contract change is truly required, do not silently diverge: report it.
- **Dependencies available** (see `gradle/libs.versions.toml`): core-ktx, activity-compose, lifecycle
  (runtime-compose, viewmodel-compose, process), navigation-compose, work-runtime-ktx, exifinterface,
  heifwriter, documentfile, datastore-preferences, Compose BOM (material3, icons-extended), coroutines,
  media3 (transformer, effect, common; video only), kotlinx-serialization-json, junit4 + coroutines-test for JVM unit tests. No Room/KSP, no Coil, no Hilt.
- **Threads.** All decoding/encoding/IO on `Dispatchers.IO`/`Default`. Never block the main thread.
- **Strings.** User-facing text is plain, non-technical, honest. Each UI module keeps its own
  `res/values/strings_<module>.xml` (prefix names with the module, e.g. `shell_`, `flows_`, `jobs_`).
- **Honesty rules from the spec** (apply everywhere): never claim lossy is lossless; never claim identical
  quality; never report potential savings of copies as freed space; never label an oversized result as a
  successful target; report metadata/transparency/HDR limitations instead of claiming success.

## Module ownership

| Module | Owns (under `app/src/main/java/app/photocompressor/`) | Tests |
|---|---|---|
| codec (pure JVM) | `engine/codec/**` | `app/src/test/.../engine/codec/**` |
| engine (Android) | `engine/android/**` | `app/src/test/.../engine/android/**`, `app/src/androidTest/.../engine/**` |
| storage | `storage/AndroidStorage.kt` + new files in `storage/` | `app/src/test/.../storage/**` |
| jobs | `jobs/**` except `JobsApi.kt` | `app/src/test/.../jobs/**` |
| ui-shell | `MainActivity.kt`, `ui/theme/**`, `ui/components/**`, `ui/home/**`, `ui/settings/**`, `ui/AppNavHost.kt`, `settings/**` impl | — |
| ui-flows | `ui/single/**`, `ui/batch/**`, `ui/job/**` | — |

## Engine

### Inspection (`CompressionEngine.inspect`)
Read the first `FormatSniffer.HEADER_BYTES` to identify the container by content. Unsupported containers →
`InspectResult.Unsupported(UNSUPPORTED_FORMAT, "GIF images are not supported")` etc. Animated/multi-frame
(APNG, animated WebP, HEIF sequence) → `ANIMATED_NOT_SUPPORTED` — never flatten. Bounds via
`BitmapFactory.Options.inJustDecodeBounds` (ImageDecoder header callback for HEIC). Orientation and
"has EXIF" via `androidx.exifinterface.ExifInterface(InputStream)`. Alpha: PNG color type / tRNS from IHDR,
WebP VP8X/VP8L flags, otherwise decoder `hasAlpha` after decode. Wide gamut/HDR: decoder color space (not sRGB),
HEIF 10-bit, or gainmap (API 34 `Bitmap.hasGainmap`). Size: provider-reported, else count bytes.
Opening errors: `FileNotFoundException`/`SecurityException` → `ACCESS_DENIED` ("can't open — it may have
been moved, deleted, or access expired; select it again"); provider IO errors on cloud items →
`NOT_AVAILABLE_OFFLINE` ("This photo isn't stored on the device and can't be downloaded offline").

### Decoding & memory
Decode the full image once per item (`ImageDecoder` on API 28+, `ALLOCATOR_SOFTWARE`, mutable false; request
`ColorSpace.SRGB` only when the source is sRGB, otherwise keep the source color space and disclose limits).
Do **not** apply EXIF rotation when decoding (pixels stay in stored orientation) — see "Orientation".
Memory guard: required = w*h*4 (×~2.5 for working copies); if it exceeds ~40% of `Runtime.maxMemory()` and
no resize was requested, fail with `TOO_LARGE` and a clear message ("This photo is too large to process on
this device without reducing its resolution; enable resizing to compress it"). When a resize was requested,
decode with a target size (ImageDecoder `setTargetSize`, or `inSampleSize` + final scale) so the full image
is never held. Catch `OutOfMemoryError` per item → `OUT_OF_MEMORY` and continue. Recycle bitmaps promptly.

### Orientation and metadata
- Visual orientation must be preserved. Two strategies:
  - **Keep stored pixels + copy EXIF (incl. Orientation)** when metadata policy is PRESERVE and the output
    format supports EXIF writing (JPEG/PNG/WebP via ExifInterface `saveAttributes` on the output file).
  - **Bake orientation into pixels** (rotate/flip the bitmap, write Orientation=1 or no EXIF) when metadata
    is REMOVE, when the output can't carry EXIF, or when resizing (simpler and always correct).
- PRESERVE: copy all readable EXIF tags from source to output (ExifInterface attributes list), but fix up
  pixel dimensions tags (`ImageWidth/Length`, `PixelXDimension/PixelYDimension`) and drop the embedded
  thumbnail if dimensions changed. HEIC output: `HeifWriter.addExifData` when possible, otherwise bake
  orientation and add note "Metadata could not be kept in HEIC on this device".
- REMOVE: write no EXIF/XMP. Note on the result: "Photo metadata (camera, location) removed".
- ICC/color: when converting a non-sRGB source, keep the decoder's color space if the encoder supports it
  (Bitmap.compress embeds ICC for JPEG/PNG/WebP when the bitmap has a non-sRGB color space); otherwise add
  a disclosure note. HDR gainmaps may be lost on re-encode → note "HDR effect may be reduced".
- Size measurement always happens **after** metadata is written (final file length).

### Encoding
- JPEG/WebP lossy: `Bitmap.compress` (WEBP_LOSSY/WEBP_LOSSLESS on API 30+; on 29 `WEBP` with quality 100 is
  lossless). PNG: our `PngOptimizer` (lossless, best color type, adaptive filters, deflate 9) — usually far
  smaller than `Bitmap.compress(PNG)`; take the smaller of both. HEIC: `androidx.heifwriter.HeifWriter`
  (INPUT_MODE_BITMAP, quality) only if `DeviceCodecCapabilities.canEncodeHeic` (HEVC encoder present, probed
  once by actually encoding a tiny image in a try/catch; cache the result).
- Transparency: if the source has alpha and the target format cannot store it (JPEG/HEIC), Smart Auto never
  chooses it; in Manual with an explicit JPEG/HEIC choice, flatten onto white **and** add the note
  "Transparency was removed because JPEG/HEIC can't store it".
- Verify every chosen output: decode bounds + a sampled full decode (`inSampleSize` so ≤ ~1 MP) must succeed
  and dimensions must match; otherwise discard it (fall back or Failed(CORRUPT)).

### Smart Auto (default)
Per image, with dimensions preserved (unless the user enabled resizing) and output format = source format
when encodable (HEIC without encoder → `Skipped(FORMAT_UNAVAILABLE, "HEIC can't be encoded on this device —
choose JPEG in Manual to compress it")` — never silently convert):
- **JPEG**: candidates by quality using `QualitySearch.lowestPassing` over `[floor, ceiling]` where
  ceiling = min(95, estimatedJpegQuality ?: 92) and floor = 60. A candidate passes when the perceptual check
  passes (below). Pick the smallest passing candidate.
- **WebP lossy source**: same search with WEBP_LOSSY, alpha preserved. **WebP lossless**: try lossless re-encode.
- **PNG**: lossless only — `PngOptimizer.encode` (+ compare with `Bitmap.compress(PNG)`), keep the smaller. No
  quantization in Smart Auto.
- **HEIC** (when encodable): quality search like JPEG with HeifWriter.
- **Perceptual check**: choose representative regions in visual space: up to 6 tiles of 256×256 (clipped)
  — the highest-variance (most detailed) tiles from a coarse grid, plus 1–2 smooth tiles (gradients show
  banding/blocking) — plus a whole-image comparison at ≤ 512 px on the long side. Decode only those regions
  of the candidate with `BitmapRegionDecoder` on the candidate file (no full second decode). Compute
  `Ssim.ssim` per region. Pass if min tile SSIM ≥ 0.975 **and** mean tile SSIM ≥ 0.985 **and** the
  downscaled whole-image SSIM ≥ 0.990. Thresholds live in one `SmartThresholds` object for benchmarking.
- **Never bigger**: only accept a result if `size ≤ original × 0.97` and at least 2 KiB smaller (meaningful
  saving). Otherwise `Skipped(ALREADY_OPTIMIZED, "Already optimized — no smaller version without visible
  quality loss")`. Lossy results are described as "Compressed with high visual quality", never "lossless".
- If the user forced an output format in Smart Auto, run the same search in that format (transparency rule
  above still applies: Smart Auto refuses to drop alpha and reports `FORMAT_UNAVAILABLE`-style skip).

### Presets
- High quality: like Smart Auto with stricter thresholds (min tile 0.985, mean 0.99) and floor 75.
- Balanced: thresholds min 0.96 / mean 0.975, floor 55; PNG stays lossless.
- Maximum compression: thresholds min 0.93 / mean 0.95, floor 40; PNG → `ColorQuantizer` (256 colors,
  dithered) + `PngOptimizer.encodeIndexed`, accepted only if smaller; note "Maximum compression may reduce
  quality noticeably". Presets never resize unless the user set resize. Never larger than the original
  (skip as already optimized).

### Manual
- Quality(p): encode once at p (lossy codecs). Lossless outputs ignore p with a note. Result accepted even if
  not smaller? No: if larger than the original and the format/resolution didn't change, report
  `Skipped(NOT_SMALLER)`; if the user changed format or resolution, the output is saved with a note
  "The result is larger than the original" (explicitly requested conversion).
- TargetSize(maxBytes) / Reduction(pct → maxBytes = original × (100 − pct)/100): lossy codec →
  `QualitySearch.highestUnderSize(lo = 5, hi = 95)` measuring the **final file size with metadata**. If even
  q=5 is too big → `TargetNotMet(targetBytes, closest, message)` where closest is the smallest attempt if it
  is smaller than the original. Message suggests: enable resizing, choose WebP, or remove metadata.
  Lossless outputs (PNG / WebP lossless): optimize once; if it meets the target → Compressed, else
  TargetNotMet. Never mark an output above target as success.
- Resize via `ResizeMath.targetSize` on visual dimensions, high-quality downscale (`Bitmap.createScaledBitmap`
  with filtering, or ImageDecoder target size, in two steps when the ratio < 0.5).

## Video
- A job is a video job when `JobSettings.video` is set; `compression` is then ignored. Sources reuse
  `SelectedSource.Image`, so the job database needed no migration. Formats of both kinds share `MediaContainer`.
- `engine/video`: `VideoInspector` (facts from headers) → `VideoPlanner` (pure; codec, bitrate, resolution, or skip)
  → `VideoTranscoder` (Media3 Transformer) → `TransformerVideoEngine` (verifies length and a decoded frame, applies
  the size rule, adds notes). Transformer is driven from the main looper; its work runs on its own threads.
- Media3 was chosen over FFmpeg because it uses the hardware encoder, is Apache 2.0 and adds about 1 MB. FFmpeg's better
  compression comes from GPL software encoders that are far slower on phones.
- `setAttemptStreamableOutputEnabled(false)`: the default reserves 400 KB per file.
- Only the capture date is copied to the output; location and other metadata are dropped.
- MOV and MP4 are told apart by content (`VideoFormat.sniff`), because an MP4 must not be written into a `.mov` file.
- Work files (photos and videos) live in `noBackupFilesDir/work`, not the cache, which Android may empty when storage runs
  low. `reconcile()` removes strays.
- `OriginalReplacer.recoverInterrupted()` runs at app start and before every job, so an original left half-written by a
  killed process is restored before anything reads it.
- One video encodes at a time, across jobs. Per-file progress lives in `ItemProgressTracker` (memory only). An interrupted video restarts.
- Texts that say "photo" have video versions in `strings_video.xml`, selected by `mediaString`/`mediaRes` (`MediaText.kt`).
- `VideoSpeedBenchmark` measures speed on a real device; push clips to `/data/local/tmp/videobench/` first.

## Storage
- **Copies (default)**: album via MediaStore (`Images.Media.EXTERNAL_CONTENT_URI` volume `external_primary`,
  `RELATIVE_PATH = Pictures/Compressed Photos`, `IS_PENDING=1` while writing, then 0). Unique names: query
  existing `DISPLAY_NAME`s in that relative path (case-insensitive) and use `FileNaming.uniqueName`; read back
  the final `DISPLAY_NAME` after insert (MediaStore may rename). Custom folder: persisted SAF tree;
  `DocumentsContract.createDocument(parentDocUri, mime, name)`; collisions checked by a child-name query; on
  failure delete the created document. Verify the published size equals the engine output size.
- **Replace**: only SAF document URIs with `FLAG_SUPPORTS_WRITE` (from "Browse files"/OpenDocument or from a
  folder tree) are replaceable. Photo Picker URIs are read-only → `NOT_REPLACED(REPLACE_NOT_SUPPORTED)` with
  "Photos chosen with the photo picker can't be replaced. The original was kept — you can save a copy
  instead." Same-format: backup → write "wt" → read-back verify (length + SHA-256) → restore on failure →
  delete backup. Format changed: save a new file (in the same tree folder if the item came from a folder tree,
  else the fallback destination), mark `originalDeletionPending`; originals are deleted only after the user
  confirms in the job screen (`JobRepository.confirmOriginalDeletions`). API 29 has no MediaStore write
  requests; this design does not need them.
- **Space**: check `StorageSpace.hasRoomFor` before each item; when false, the job pauses
  (`PAUSED_LOW_STORAGE`) with an explanation; the item returns to PENDING.

## Jobs
- SQLite (`SQLiteOpenHelper`, WAL) tables: `jobs(id, kind, status, settings_json, created_at, status_message,
  current_item_name, ...)`, `job_sources(job_id, json, scanned)`, `items(...)` mirroring `JobItem` with an
  index on (job_id, position) and (job_id, status). Settings JSON via kotlinx.serialization.
- One unique WorkManager work per job (`job-<id>`, `ExistingWorkPolicy.KEEP`/`REPLACE` for resume). The
  worker calls `setForeground` immediately with an ongoing progress notification (channel "Compression"),
  type `FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING` on API 35+, `DATA_SYNC` on 29–34, a Cancel action
  (`WorkManager.createCancelPendingIntent`) and a content intent opening MainActivity with `EXTRA_JOB_ID`.
  If `setForeground` fails (e.g. background start restrictions), continue as normal work and note it.
- Processing is sequential (bounded concurrency 1; images are large), with per-item: mark PROCESSING →
  space check → engine.compress into `cacheDir/work/<jobId>/<itemId>/` → save (copy or replace) → persist
  terminal state → delete the work dir. Progress persisted per item so resume never redoes completed items
  (outputUri recorded immediately after saving).
- Cancellation (user): mark job CANCELED, PENDING/PROCESSING items → CANCELED, delete work dirs, keep outputs.
- OS stop (`isStopped` without user cancel, FGS timeout via `onStopped`/`stopReason`): job → INTERRUPTED with
  message "Android stopped this job before it finished. N photos left. Tap Resume to continue." Never COMPLETED.
- `reconcile()` at app start: active jobs without running work → INTERRUPTED.
- Notifications: progress "12 of 500 · 3 skipped · 1 failed"; final "Done: 480 compressed, 15 skipped, 5 failed";
  interrupted/paused notifications. POST_NOTIFICATIONS is requested by the UI before starting a batch on 33+.
- In-app gallery (`ui/gallery`): "Add photos" in a batch asks for READ_MEDIA_IMAGES (Android 13+, plus
  READ_MEDIA_VISUAL_USER_SELECTED for partial access on 14+) or READ_EXTERNAL_STORAGE (Android 10–12) and shows
  MediaStore images in its own grid, because the system Photo Picker caps each pick (usually at 100). No selection
  limit; long-press-drag range selection with edge auto-scroll; per-album select all. Denied access falls back to the
  Photo Picker. Gallery URIs (content://media/…/images/media/ID) are read-only to the app, so REPLACE keeps those
  originals unchanged and the setup screen warns about them like Photo Picker URIs.
- Picked URIs: try `takePersistableUriPermission` (read; plus write in REPLACE mode); ignore failures
  (limit reached / not persistable). If a source becomes unreadable later → item FAILED(ACCESS_DENIED).
  Release grants when the job is deleted.

## UI
- Material 3, dynamic color (31+) with a calm green brand fallback scheme, light/dark/system.
- Routes: `home`, `single`, `batch`, `settings`, `job/{jobId}`. Notification → `job/{jobId}`.
- State in ViewModels (survive rotation); active job state comes from the database, so nothing is lost on
  rotation or process recreation. Big lists use `LazyColumn` with stable keys.
- Setup screens (single, batch, video) show no settings until something is picked. After that they show the selection, a
  short summary of what will happen (`SetupCard`) and the start button. Every choice sits under "Advanced settings",
  closed by default, one line per option with its current value. Warnings that affect the job stay outside it.
- App text uses short plain sentences, with no long dashes.
- Comparison: before/after drag-divider view with pinch-zoom/pan, both images decoded at display size
  (orientation-correct) off the main thread.
- Accessibility: content descriptions, 48dp touch targets, semantic headings, no color-only status.
