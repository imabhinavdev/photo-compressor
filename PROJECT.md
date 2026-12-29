Android Photo Compressor
Product and development requirements
Version: 1.0
Date: 8 December 2026
Platform: Android (native)
Implementation: Kotlin and Jetpack Compose
App name: Working title, to be decided later
1. Product objective
Build a simple, fast, completely free Android application that reduces the storage occupied by photos while retaining as much visual quality as possible. The app must support both single-photo compression and unlimited batch compression, entirely on the device.

The product should remain focused on photo compression. There must be no account, login, subscription, advertisement, paywall, server, cloud processing, or artificial usage limit.
2. Core features
1. Compress a single photo.
2. Compress multiple photos in one batch, with no app-imposed limit on the number of photos.
3. Select individual photos, multiple photos, or all supported photos in an accessible folder.
4. Automatically choose suitable compression settings for each photo using Smart Auto mode.
5. Offer manual compression options for users who want more control.
6. Save compressed photos as new copies or replace original photos with explicit user consent.
7. Continue long-running batch jobs in the background when Android permits.
8. Show compression progress, storage savings, and before-and-after previews.
3. Main user experience
3.1 Home screen
Display two primary actions:
- Compress a photo
- Compress multiple photos
Also provide a small Settings action. Do not require users to create an account, watch an advertisement, or navigate through introductory screens to begin.

Use a clean, minimal, modern interface with clear buttons, accessible typography, and light, dark, and system-default themes.
3.2 Single-photo compression
1. The user chooses Compress a photo.
2. The Android system picker opens and allows one supported photo to be chosen.
3. The app displays a thumbnail, filename, original file size, dimensions, and format.
4. Smart Auto is selected by default. The user may switch to Manual or choose a preset.
5. The user chooses an output option and starts compression.
6. The app shows a progress indicator and saves the result automatically upon successful completion.
7. Display the result, including a before-and-after comparison and options to open, share, or compress another photo.
3.3 Batch compression
1. The user chooses Compress multiple photos.
2. The user can select multiple images through the Android photo picker, add more images through additional selections, or select an entire supported folder.
3. Show the selected photo count and total original size when available. Allow removal of individual items, clearing the list, and adding more photos.
4. Allow the user to configure compression and save settings once for the whole batch.
5. In Smart Auto, analyze and compress each photo individually rather than applying one fixed quality percentage to every image.
6. Start compression and display progress with successful, skipped, and failed counts.
7. Save each successful result without waiting for all photos to finish.
8. Display a summary when the job completes, with per-image results and error details. Allow retrying eligible failed items.
Unlimited means no artificial app-imposed batch size, daily allowance, or paid tier. Android's picker and document providers may enforce their own restrictions. Support adding photos in repeated selections and selecting accessible folders so those limits do not become a limit on the total batch. Available device storage, memory, file permissions, and operating-system restrictions still apply.
3.4 Background processing
- A user-started batch should continue when the app is minimized or its screen is no longer visible, subject to Android background-execution policies.
- Show a system notification with progress and a Cancel action where supported.
- Opening the notification should return the user to the job's progress screen.
- Allow cancellation inside the app. Stop pending work promptly, preserve already completed outputs, and remove incomplete temporary files.
- Keep track of unfinished items locally so that interrupted jobs can be resumed or retried safely when Android allows it.
- If Android stops or restricts a job, explain its state and offer Resume rather than falsely reporting completion. Do not promise uninterrupted execution after force-stop or beyond OS limits.
4. Compression modes
4.1 Smart Auto (default)
Smart Auto is the primary feature and must prioritize visual quality.

For each photo:
- Inspect the source format, dimensions, file size, transparency, orientation, and other available characteristics.
- Select a compatible encoding strategy according to the specific image.
- Preserve the original pixel dimensions by default.
- Keep the original output format when suitable and supported; do not silently convert a transparent image into a format that loses its transparency.
- Prefer lossless optimization where it can deliver meaningful savings. Where lossy compression is appropriate, evaluate candidate encodings and choose the smallest result that passes a conservative visual-quality threshold.
- Use an image-appropriate quality assessment, such as structural similarity or an equivalent perceptual comparison on representative regions, alongside format-aware quality safeguards. Benchmark quality thresholds using real photos, screenshots, and detailed images.
- Do not use one hard-coded quality value for every image. Do not assume that a fixed percentage always represents equivalent quality across formats or files.
- Preserve visual orientation, aspect ratio, applicable color information, and transparency.
- If no suitable smaller result can be produced, skip compression and report that the image is already optimized. Never increase file size in Smart Auto simply to mark an item as compressed.
- Do not claim lossy compression is lossless or guarantee that a compressed file has absolutely identical visual quality.
Smart Auto must not reduce resolution unless the user explicitly enables resizing. There is no guaranteed percentage of storage reduction: achievable savings depend on the source image.
4.2 Compression presets
Offer readable presets that require no technical knowledge:
Preset	Goal
High quality	Prioritize detail retention with moderate compression.
Balanced	Balance visual quality and smaller file size.
Maximum compression	Prefer smaller files, with a clear indication that quality loss may be more noticeable.


Presets must use format-appropriate behavior. Resolution changes require an explicit user setting.
4.3 Manual compression
Provide the following controls:
Control	Requirement
Quality	Adjustable quality percentage for codecs where it applies, with lower values explained as potentially causing greater quality loss.
Target file size	Set a maximum file size in KB or MB, applied individually to each selected photo.
Size reduction	Choose a desired reduction percentage relative to the original file size, applied individually to each selected photo.
Resolution	Keep original dimensions or resize by percentage, maximum width/height, or explicitly specified dimensions. Preserve aspect ratio by default and do not upscale by default.
Output format	Original/automatic, JPEG, PNG, WebP, or HEIC/HEIF when encoding is supported on the device.
Metadata	Preserve supported metadata by default, or remove optional personal metadata.


Manual modes should distinguish between a quality-based objective and a size-based objective (target KB/MB or reduction percentage). Avoid conflicting simultaneous targets. Quality may be adjusted internally to meet a size target, while dimensions remain unchanged unless resizing is authorized.

For size-target compression, iteratively evaluate encoded outputs and confirm the actual final file size, including any preserved metadata. If a target cannot be reached within the chosen quality and resolution constraints, show that it could not be met and offer a smaller resolution, lower quality, different compatible format, or closest attainable result. Do not label an oversized output as successful target compression.

Lossless formats may not support an equivalent quality slider or arbitrary file-size target. Hide or disable inapplicable options with an explanation.
5. Supported images
Format	Input	Output	Notes
JPEG / JPG	Yes	Yes	Standard photo compression, adjustable lossy quality.
PNG	Yes	Yes	Preserve transparency and prefer lossless optimization when retaining PNG.
WebP	Yes, static images	Yes	Support lossy or lossless output as device capabilities permit. Preserve transparency.
HEIC / HEIF	Yes, when decodable on device	When supported	Detect device capabilities. If native encoding is unavailable, offer a compatible alternative with user awareness.


- Correctly recognize formats using MIME/type and actual file content rather than filename extension alone.
- Do not silently flatten or discard frames from animated or multi-image files.
- Video is covered in section 5.1. No requirement for animated GIF/WebP, RAW, PDF, or document compression in the initial release.
- Clearly report unsupported, corrupted, inaccessible, or incompatible images without crashing or stopping the entire batch.
- Correctly handle orientation from EXIF metadata. Preserve supported color profiles and image characteristics where possible; clearly disclose incompatible conversions, including transparency or HDR/color limitations.
5.1 Videos
- One or more videos per job, chosen with the system picker, Browse files or the share sheet. No folder scanning.
- Output is MP4: H.264, or HEVC when the source is HEVC and the device has a hardware HEVC encoder.
- Options: High quality, Balanced or Smallest; a maximum resolution (never enlarged); remove audio.
- A video that can't get meaningfully smaller is skipped. A larger result never replaces an original.
- The capture date is kept. The stored location is removed, and the result says so.
- Copies are saved to Movies/Compressed Videos or a chosen folder. Replacing follows the same safety rules as photos; videos whose extra audio, video or subtitle tracks, resolution or HDR colors would be lost are never replaced.
- A video that needs more free space than the device has fails on its own, saying how much is needed; the rest of the job continues.
- Speed matters: use the device's hardware encoder, and warn when it has none.
6. File saving and original-photo safety
6.1 Save as new copies (default)
- Compressed images must be saved as actual, accessible files, not only kept in the app cache.
- Retain all original photos unchanged.
- Default to a dedicated gallery album (suggested name: Compressed Photos).
- Allow the user to choose an accessible custom destination folder.
- Publish gallery outputs through Android's shared media storage and respect folder-provider behavior.
- Use descriptive filenames such as IMG_1234_compressed.jpg and increment unique suffixes when a filename already exists.
- Derive the extension and MIME type from the actual output format.
- Never overwrite an unrelated file due to a naming collision.
- Where supported, grant appropriate access to saved files so the user can view or share them from other apps.
6.2 Replace originals (optional)
- Show an explicit Replace original photos option. It must not be enabled by default.
- Present a clear confirmation explaining that replacing originals can permanently discard original quality or metadata. For batches, show the number of selected originals.
- Use Android's platform-required write, modification, trash, or delete consent mechanisms. Never bypass them or assume access to every original file.
- Fully compress, verify that the output decodes correctly, verify file size, and stage the output before altering an original.
- Do not truncate or delete the source before a verified output has been safely saved. Only perform a replacement when the provider supports a safe operation or recovery strategy.
- If a format changes, do not write bytes of the new format into an incompatible extension or MIME type. Save a verified new format-correct file and obtain explicit consent before removing the old file, when allowed.
- Skip replacement if the compressed result is invalid, not smaller unless the user explicitly requested a conversion or other alteration, or permissions are unavailable.
- If safe replacement is not possible, retain the original and offer to save a new copy.
- Handle partial batch replacements individually and report which photos remain unchanged.
6.3 Metadata and privacy
- Preserve supported metadata by default when compatible with the output format.
- Offer a Remove photo metadata option to strip supported optional EXIF, location/GPS, camera and other personal metadata.
- Always handle orientation correctly, even when metadata removal is selected.
- Do not remove information required to display the image correctly.
- If metadata stripping or preservation cannot be fully achieved for an output format, report the limitation rather than claiming success incorrectly.
7. Progress and results
7.1 During compression
Display:
- Number of processed photos out of the total (or scanning state while an accessible folder is enumerated).
- Overall progress indicator.
- Current filename or progress item.
- Counts of compressed, skipped and failed photos.
- Total space saved so far.
- Cancel action.
The interface must stay responsive even while photos are compressed.
7.2 Single-photo result
Display:
- Original size and compressed size.
- Absolute storage saved and percentage reduction.
- Original and output dimensions and formats.
- Result status and save destination.
- Side-by-side or interactive before/after visual comparison, with zoom where practical.
- Actions to open or share the saved image and compress another photo.
7.3 Batch result
Display:
- Total selected, completed, compressed, skipped, failed, and canceled counts as applicable.
- Total original size and total output size for comparable processed items.
- Total storage saved and overall reduction percentage.
- A scrollable, efficiently rendered item list showing filenames, before/after sizes, percentage saved, and status.
- Per-image comparison and actions to open or share the corresponding successful output.
- Actions to open saved files or their destination when supported and retry failed items without duplicating completed outputs.
Calculate savings using actual bytes:
- Bytes saved = original file size - compressed file size.
- Reduction % = bytes saved / original file size × 100.
- Batch reduction % = total bytes saved / total original bytes of comparable processed files × 100.
Do not misrepresent additional storage used by new copies as disk space already freed. When saving copies, label the amount as potential storage savings or reduction in the compressed versions. Report actual freed storage only for successfully replaced originals.
8. Settings
Provide a dedicated, minimal Settings screen with:
- Preferred compression mode or preset.
- Default output format.
- Default save destination.
- Default metadata preference.
- Light, dark, or system theme.
- About and privacy information.
Store preferences locally. Users must be able to override them for individual compression jobs. Keep Save as new copies as the safe default; do not persist destructive replacement as an implicit default.
9. Native Android implementation requirements
9.1 Technology
- Kotlin and Jetpack Compose for the Android app.
- Native Android APIs for photo selection, storage access, local image decoding and encoding, job execution, notifications, and sharing.
- Native image codecs or reliable on-device image-processing libraries where additional optimization is necessary. Native NDK/C++ is optional, not mandatory.
- Use Kotlin coroutines or equivalent background processing to keep heavy work away from the main UI thread.
- Separate UI, image processing, file access, and batch job state so the engine is independently testable.
- Use a locally persisted, efficient job queue/checkpoint representation if needed for resumable large batches. Do not require a remote database or backend.
- Suggested baseline: Android 10 (API 29) or newer. Final minimum SDK and current target SDK should be selected during implementation and tested; verify codec and API availability on supported devices.
9.2 Permissions and Android compatibility
- Use Android's Photo Picker for individual selection. For batches, use an in-app gallery backed by read-only photo access (READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE) so selection has no per-pick limit; fall back to the Photo Picker when access is denied.
- Use the Storage Access Framework or suitable supported APIs for document and accessible folder selection. Request only the access necessary for the user's chosen task.
- Preserve URI access for background jobs when permitted; if access is temporary or expires, request re-selection or stage inputs safely as needed.
- Enumerate eligible folder contents efficiently. Do not assume every folder can be accessed or written.
- Avoid requiring broad all-files access.
- Save gallery images using MediaStore and use valid content URIs to open or share files.
- Request notification and legacy-device storage permissions only when applicable to the chosen supported OS versions and features.
- Comply with Android background-task, foreground-service, notification, and scoped-storage restrictions. Use an appropriate user-initiated processing strategy, with resumable checkpoints for OS interruptions.
9.3 Performance and reliability
- Do not load an entire batch of full-resolution images into memory at once.
- Process images sequentially or with bounded, adaptive concurrency based on device capacity.
- Decode previews separately at display-appropriate sizes. Release decoded buffers and temporary files promptly.
- Use safe resource limits for exceptionally large images and provide a meaningful error if processing cannot be performed without violating the user's resolution settings.
- Avoid memory exhaustion and prevent UI freezes.
- Check available storage and handle low-space conditions safely.
- Stage writes, validate outputs, publish completed results, and remove partial files after errors or cancellation. Use consistent per-item state so a resumed or retried job does not duplicate completed files.
- Treat individual errors independently; continue processing other eligible images.
- Respect battery, thermal, and OS background constraints rather than attempting unlimited simultaneous processing.
10. Privacy, business model and scope constraints
The app must be free and fully offline.
- No ads, in-app purchases, premium tiers, subscriptions, watermark, usage quotas, or batch-size paywalls.
- No accounts, signup, login, analytics, crash-reporting uploads, remote configuration, or server-side compression.
- No internet connection required, including first launch and Smart Auto.
- Do not request the INTERNET permission if no feature requires it.
- Photos and processing data must stay on the device. Opening or sharing a result is allowed only as an explicit user action.
- If a system picker exposes a cloud-backed photo that is not available offline, show a clear message and do not depend on downloading it.
- No additional photo editor, filters, camera capture workflow, or social features are required.
11. Error handling
Scenario	Required behavior
Photo already optimized	Skip it and report that further suitable compression was not possible.
Unsupported or corrupt photo	Mark the item failed with a readable reason, then continue the batch.
Insufficient storage	Stop or pause affected processing, clean incomplete outputs, and explain how to proceed.
Inaccessible source or destination	Request appropriate access or let the user choose a different location. Preserve originals.
Replacement permission denied	Keep the original; offer to save a new copy instead.
Target size cannot be achieved	Show the unmet target and available alternatives.
Job canceled	Preserve verified completed outputs and remove incomplete work.
Job interrupted by Android	Expose an accurate incomplete state and resume/retry safely when possible.
Format unavailable on device	Explain the limitation and offer a compatible format without silently changing user intent.
Filename already exists	Generate a unique filename without overwriting unrelated files.


12. Acceptance criteria
The initial release is complete only when the following scenarios are verified on representative supported Android versions and devices:
1. A local JPEG can be compressed offline from start to finish, saved, opened from the gallery, and shared.
2. A batch of mixed supported images can run without an app-imposed count limit. Test at least 500 images from repeated selections and/or an accessible folder on a device with sufficient resources.
3. A large batch does not retain all full-resolution images in memory, freeze the UI, or fail the entire batch because of one invalid item.
4. Smart Auto uses photo-specific decisions, preserves dimensions by default, prioritizes visual quality, and skips images where a suitable smaller result is unavailable.
5. Transparent PNG and WebP images preserve transparency where the chosen format supports it. No unexpected orientation or aspect-ratio changes occur.
6. Manual quality, target size, size reduction, resolution, format, and metadata controls work for compatible codecs.
7. Measured final file size matches any successful target-size claim, including metadata.
8. The user can save files to the dedicated album or an accessible custom folder without modifying originals when saving copies.
9. Replacement never destroys an original before a verified output is safely available and required consent is obtained; failure and denied-permission cases leave originals intact.
10. Batch processing continues when minimized where permitted, shows notification progress where supported, and can be canceled or recovered after interruption without duplicating completed files.
11. Before/after size, savings calculations and statuses are accurate and distinguish smaller copies from real freed storage.
12. The app works in airplane mode on locally available photos with no accounts, ads, subscriptions, artificial caps, required internet connection, or remote image uploads.
13. Light and dark mode, screen rotation, navigation, and basic accessibility work without losing active job state.
14. Output results are valid, viewable files with correct extensions and MIME types, and unsupported inputs are reported safely.
13. Implementation priorities
Phase 1: Native app foundation, single-photo selection, Smart Auto, manual controls, and safe saving as copies.
Phase 2: Multiple-photo and folder selection, scalable batch queue, background processing, notifications, and recovery.
Phase 3: Custom destinations, replacement with consent, metadata options, result comparison, and settings.
Phase 4: Codec compatibility, image-quality benchmarking, large-batch performance, privacy checks, and release validation.

All four phases are part of the initial specification. The order is an implementation recommendation, not a suggestion to omit requirements.
14. Decisions and constraints for implementation
The feature decisions above reflect the product owner's answers. The app name, precise minimum supported Android version, compression algorithms and quality thresholds, library choices, and final visual branding remain implementation decisions. The default album name, proposed test batch size, suggested Android baseline, and build order are recommendations rather than separately confirmed preferences.

Android's system picker limits, codec availability, scoped-storage rules and background execution policies are not controlled by the application. Implement graceful handling rather than promising access to every file or uninterrupted execution on every device.
Android technical references
- Photo Picker: https://developer.android.com/training/data-storage/shared/photo-picker
- Shared media storage and user consent: https://developer.android.com/training/data-storage/shared/media
- Supported formats: https://developer.android.com/media/platform/supported-formats
- Long-running work: https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running
- Foreground service timeouts: https://developer.android.com/develop/background-work/services/fgs/timeout