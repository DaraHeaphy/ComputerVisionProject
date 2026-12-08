# Scan fixture format

Each scan is a directory with a UTF-8 `index.json` and one packed binary file
per image plane. The array order in `keyframes` is capture order. The
`scanVolume` is the volume selected for the scan.

```json
{
  "version": 1,
  "scanVolume": {
    "worldFromObject": [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1],
    "sizeMetres": [0.5, 0.5, 0.5]
  },
  "keyframes": [
    {
      "id": 0,
      "timestampNs": 1234567890123,
      "intrinsics": {"fx": 500.0, "fy": 500.0, "cx": 319.5, "cy": 239.5, "width": 640, "height": 480},
      "arWorldFromCamera": [1, 0, 0, 0, 0, -1, 0, 0, 0, 0, -1, 0, 0, 1, 1, 1],
      "grayFile": "0-gray.bin",
      "rgbFile": "0-rgb.bin"
    }
  ]
}
```

- IDs are unique within the scan. Timestamps are integer capture-clock values
  in nanoseconds.
- Matrices are 16 numbers in column-major order, with translations in metres.
  Camera poses transform OpenCV camera axes (right, down, forward) into
  the right-handed, Y-up AR world. The volume pose maps its bottom centre to
  the support plane. Its dimensions are positive and in XYZ order.
- File fields contain filenames relative to `index.json`, with no path
  separators. Each plane is row-major with no padding or header. Images stay
  in sensor orientation.
- `grayFile` contains one unsigned luminance byte per pixel. `rgbFile`
  contains three unsigned bytes per pixel in R, G, B order. Both use the
  keyframe's intrinsics and dimensions.
- Depth is optional. When available, add a `depth` object to the keyframe
  with `intrinsics` at depth resolution, `depthMmFile` for one little-endian
  unsigned 16-bit millimetre value per pixel, and `confidenceFile` for one
  unsigned byte per depth pixel. A depth value of zero marks an invalid sample.

Readers should reject unsupported versions, mismatched plane sizes, and
missing required files. Writers should omit `depth` when depth is unavailable.
