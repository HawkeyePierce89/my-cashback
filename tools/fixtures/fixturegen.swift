// Fixture generator for the cashback parser. Developer tool only; not part of the app build.
//
// Modes:
//   fixturegen vision <image>
//       Runs Apple Vision text recognition and prints a raw OCR JSON document.
//   fixturegen annotate <image> <raw.json>
//       Reads a raw OCR JSON document (from `vision` or from the PaddleOCR container), adds the
//       brightness of every line and prints the final fixture JSON.
//   fixturegen pixels <image> <vision.json> <paddle.json>
//       Reads the committed fixtures of one screenshot and prints its brightness pixel samples
//       (`<shot>.pixels.json`): for the first, the last and the dimmest line of each engine, the
//       crop of the decoded sRGB pixels that the brightness of that line was measured on.
//
// Raw OCR JSON (intermediate, any key order, full precision):
//   {"engine": "...", "image": {"width": W, "height": H},
//    "lines": [{"text": "...", "box": {"left", "top", "right", "bottom"}, "confidence": c}]}
// Boxes are normalised to [0, 1] with a top-left origin (see docs/parser-input.md).
//
// The fixture output is deterministic: numbers have exactly four decimals, keys have a fixed order,
// lines keep the engine order and the file ends with one newline.
//
// Build and run through tools/fixtures/generate.sh.

import AppKit
import CoreGraphics
import Foundation
import Vision

struct RawBox {
    var left: Double
    var top: Double
    var right: Double
    var bottom: Double
}

struct RawLine {
    var text: String
    var box: RawBox
    var confidence: Double
}

struct RawPage {
    var engine: String
    var width: Int
    var height: Int
    var lines: [RawLine]
}

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data("fixturegen: \(message)\n".utf8))
    exit(1)
}

func loadImage(_ path: String) -> CGImage {
    let url = URL(fileURLWithPath: path)
    guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
          let image = CGImageSourceCreateImageAtIndex(source, 0, nil)
    else { fail("cannot decode image \(path)") }
    return image
}

// MARK: - Vision

func recogniseWithVision(imagePath: String) -> RawPage {
    let image = loadImage(imagePath)
    let request = VNRecognizeTextRequest()
    request.revision = VNRecognizeTextRequestRevision3
    request.recognitionLevel = .accurate
    request.recognitionLanguages = ["ru-RU", "en-US"]
    request.usesLanguageCorrection = true
    do {
        try VNImageRequestHandler(cgImage: image, options: [:]).perform([request])
    } catch {
        fail("Vision failed on \(imagePath): \(error)")
    }
    var lines: [RawLine] = []
    for observation in request.results ?? [] {
        guard let candidate = observation.topCandidates(1).first else { continue }
        // Vision boxes are normalised with a bottom-left origin.
        let r = observation.boundingBox
        let box = RawBox(left: Double(r.minX), top: Double(1 - r.maxY), right: Double(r.maxX), bottom: Double(1 - r.minY))
        lines.append(RawLine(text: candidate.string, box: box, confidence: Double(candidate.confidence)))
    }
    return RawPage(engine: "vision", width: image.width, height: image.height, lines: lines)
}

// MARK: - Raw JSON

func double(_ value: Any?, _ what: String) -> Double {
    guard let number = value as? NSNumber else { fail("raw JSON: \(what) is not a number") }
    return number.doubleValue
}

func readRawPage(_ path: String) -> RawPage {
    guard let data = FileManager.default.contents(atPath: path),
          let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    else { fail("cannot read raw JSON \(path)") }
    guard let engine = root["engine"] as? String else { fail("raw JSON: missing engine") }
    guard let image = root["image"] as? [String: Any] else { fail("raw JSON: missing image") }
    guard let rawLines = root["lines"] as? [[String: Any]] else { fail("raw JSON: missing lines") }
    let lines = rawLines.map { line -> RawLine in
        guard let text = line["text"] as? String else { fail("raw JSON: line without text") }
        guard let box = line["box"] as? [String: Any] else { fail("raw JSON: line without box") }
        return RawLine(
            text: text,
            box: RawBox(
                left: double(box["left"], "box.left"),
                top: double(box["top"], "box.top"),
                right: double(box["right"], "box.right"),
                bottom: double(box["bottom"], "box.bottom")
            ),
            confidence: double(line["confidence"], "confidence")
        )
    }
    return RawPage(
        engine: engine,
        width: Int(double(image["width"], "image.width")),
        height: Int(double(image["height"], "image.height")),
        lines: lines
    )
}

func writeRawPage(_ page: RawPage) -> String {
    let lines = page.lines.map { line in
        let b = line.box
        return "{\"text\": \(jsonString(line.text)), \"box\": {\"left\": \(b.left), \"top\": \(b.top), "
            + "\"right\": \(b.right), \"bottom\": \(b.bottom)}, \"confidence\": \(line.confidence)}"
    }
    return "{\"engine\": \(jsonString(page.engine)), \"image\": {\"width\": \(page.width), \"height\": \(page.height)}, "
        + "\"lines\": [\(lines.joined(separator: ", "))]}\n"
}

// MARK: - Brightness

/// The decoded image as 8-bit sRGB RGBA, the first row being the top row of the image.
struct SRGBBitmap {
    let width: Int
    let height: Int
    let rgba: [UInt8]

    init(image: CGImage) {
        let width = image.width
        let height = image.height
        self.width = width
        self.height = height
        let bytesPerRow = width * 4
        var pixels = [UInt8](repeating: 0, count: bytesPerRow * height)
        guard let space = CGColorSpace(name: CGColorSpace.sRGB) else { fail("cannot create the sRGB colour space") }
        // The context writes through its data pointer when drawing, so the pointer must stay valid for
        // the whole lifetime of the context: create, draw and release it inside withUnsafeMutableBytes.
        let drawn = pixels.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(
                data: buffer.baseAddress,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: bytesPerRow,
                space: space,
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
            ) else { return false }
            context.interpolationQuality = .none
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        if !drawn { fail("cannot create a bitmap context") }
        self.rgba = pixels
    }
}

/// The pixel rect of a normalised box: rounded outward to whole pixels and clipped to the image.
/// `x0..<x1` and `y0..<y1`; nil when nothing is left.
struct PixelRect {
    let x0: Int
    let y0: Int
    let x1: Int
    let y1: Int

    init?(box: RawBox, width: Int, height: Int) {
        x0 = max(0, Int((box.left * Double(width)).rounded(.down)))
        x1 = min(width, Int((box.right * Double(width)).rounded(.up)))
        y0 = max(0, Int((box.top * Double(height)).rounded(.down)))
        y1 = min(height, Int((box.bottom * Double(height)).rounded(.up)))
        guard x1 > x0, y1 > y0 else { return nil }
    }
}

/// Luminance plane of an image in sRGB, Y = 0.2126 R + 0.7152 G + 0.0722 B with R, G, B on 0..1.
struct LuminancePlane {
    let width: Int
    let height: Int
    let values: [Double]

    init(bitmap: SRGBBitmap) {
        width = bitmap.width
        height = bitmap.height
        let pixels = bitmap.rgba
        var values = [Double](repeating: 0, count: width * height)
        for i in 0..<(width * height) {
            let r = Double(pixels[i * 4]) / 255
            let g = Double(pixels[i * 4 + 1]) / 255
            let b = Double(pixels[i * 4 + 2]) / 255
            values[i] = 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        self.values = values
    }

    /// Brightness of a normalised box, as defined in docs/parser-input.md, or nil for an empty box.
    func brightness(of box: RawBox) -> Double? {
        guard let rect = PixelRect(box: box, width: width, height: height) else { return nil }
        var ys: [Double] = []
        ys.reserveCapacity((rect.x1 - rect.x0) * (rect.y1 - rect.y0))
        for y in rect.y0..<rect.y1 {
            let row = y * width
            for x in rect.x0..<rect.x1 { ys.append(values[row + x]) }
        }
        let sorted = ys.sorted()
        let n = sorted.count
        let background = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2
        let deviations = ys.map { abs($0 - background) }.sorted(by: >)
        let textCount = max(1, n / 5)
        let sum = deviations[0..<textCount].reduce(0, +)
        return sum / Double(textCount)
    }
}

// MARK: - Fixture output

func jsonString(_ s: String) -> String {
    var out = "\""
    for scalar in s.unicodeScalars {
        switch scalar {
        case "\"": out += "\\\""
        case "\\": out += "\\\\"
        case "\n": out += "\\n"
        case "\r": out += "\\r"
        case "\t": out += "\\t"
        default:
            if scalar.value < 0x20 {
                out += String(format: "\\u%04x", scalar.value)
            } else {
                out.unicodeScalars.append(scalar)
            }
        }
    }
    return out + "\""
}

func clamp01(_ value: Double) -> Double { min(1, max(0, value)) }

/// Rounds to four decimals and always prints exactly four decimals.
func fixed4(_ value: Double) -> String {
    let rounded = (value * 10_000).rounded() / 10_000
    let text = String(format: "%.4f", rounded)
    return text == "-0.0000" ? "0.0000" : text
}

func annotate(imagePath: String, rawPath: String) -> String {
    let image = loadImage(imagePath)
    let page = readRawPage(rawPath)
    if page.width != image.width || page.height != image.height {
        fail("raw JSON size \(page.width)x\(page.height) does not match image \(image.width)x\(image.height)")
    }
    let plane = LuminancePlane(bitmap: SRGBBitmap(image: image))
    var entries: [String] = []
    for line in page.lines {
        // Engines may report boxes slightly outside the image; clamp, round, and skip anything
        // that does not remain a valid box, so every fixture box satisfies left < right, top < bottom.
        let left = fixed4(clamp01(line.box.left))
        let top = fixed4(clamp01(line.box.top))
        let right = fixed4(clamp01(line.box.right))
        let bottom = fixed4(clamp01(line.box.bottom))
        guard Double(left)! < Double(right)!, Double(top)! < Double(bottom)! else { continue }
        let box = RawBox(left: Double(left)!, top: Double(top)!, right: Double(right)!, bottom: Double(bottom)!)
        let brightness = plane.brightness(of: box).map { fixed4(clamp01($0)) } ?? "null"
        entries.append(
            """
                {
                  "text": \(jsonString(line.text)),
                  "box": {"left": \(left), "top": \(top), "right": \(right), "bottom": \(bottom)},
                  "confidence": \(fixed4(clamp01(line.confidence))),
                  "brightness": \(brightness)
                }
            """
        )
    }
    var out = "{\n"
    out += "  \"engine\": \(jsonString(page.engine)),\n"
    out += "  \"image\": {\"width\": \(page.width), \"height\": \(page.height)},\n"
    if entries.isEmpty {
        out += "  \"lines\": []\n"
    } else {
        out += "  \"lines\": [\n" + entries.joined(separator: ",\n") + "\n  ]\n"
    }
    out += "}\n"
    return out
}

// MARK: - Pixel samples

/// Indices of the sampled lines of one fixture: the first, the last and the dimmest (the first of
/// equals), without repeats, in line order.
func sampledLines(_ page: RawPage, brightness: [Double?]) -> [Int] {
    guard !page.lines.isEmpty else { return [] }
    var picked: Set<Int> = [0, page.lines.count - 1]
    var dimmest: Int? = nil
    for (index, value) in brightness.enumerated() {
        guard let value = value else { continue }
        if dimmest == nil || value < brightness[dimmest!]! { dimmest = index }
    }
    if let dimmest = dimmest { picked.insert(dimmest) }
    return picked.sorted()
}

/// Reads the `brightness` of every line of a committed fixture, in line order.
func readBrightness(_ path: String) -> [Double?] {
    guard let data = FileManager.default.contents(atPath: path),
          let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
          let lines = root["lines"] as? [[String: Any]]
    else { fail("cannot read fixture \(path)") }
    return lines.map { ($0["brightness"] as? NSNumber)?.doubleValue }
}

func pixelSamples(imagePath: String, fixturePaths: [String]) -> String {
    let image = loadImage(imagePath)
    let bitmap = SRGBBitmap(image: image)
    var samples: [String] = []
    for path in fixturePaths {
        let page = readRawPage(path)
        if page.width != image.width || page.height != image.height {
            fail("\(path) size \(page.width)x\(page.height) does not match image \(image.width)x\(image.height)")
        }
        for index in sampledLines(page, brightness: readBrightness(path)) {
            let line = page.lines[index]
            // The committed values have four decimals; reparse their text so that the box is the exact
            // double a JSON reader gets from the fixture, as `annotate` measured it.
            let left = fixed4(line.box.left), top = fixed4(line.box.top)
            let right = fixed4(line.box.right), bottom = fixed4(line.box.bottom)
            let box = RawBox(left: Double(left)!, top: Double(top)!, right: Double(right)!, bottom: Double(bottom)!)
            guard let rect = PixelRect(box: box, width: bitmap.width, height: bitmap.height) else {
                fail("\(path) line \(index): empty pixel box")
            }
            var rgb: [UInt8] = []
            rgb.reserveCapacity((rect.x1 - rect.x0) * (rect.y1 - rect.y0) * 3)
            for y in rect.y0..<rect.y1 {
                for x in rect.x0..<rect.x1 {
                    let i = (y * bitmap.width + x) * 4
                    rgb.append(bitmap.rgba[i])
                    rgb.append(bitmap.rgba[i + 1])
                    rgb.append(bitmap.rgba[i + 2])
                }
            }
            samples.append(
                """
                    {
                      "engine": \(jsonString(page.engine)),
                      "line": \(index),
                      "text": \(jsonString(line.text)),
                      "box": {"left": \(left), "top": \(top), "right": \(right), "bottom": \(bottom)},
                      "image": {"width": \(bitmap.width), "height": \(bitmap.height)},
                      "crop": {"left": \(rect.x0), "top": \(rect.y0), "width": \(rect.x1 - rect.x0), "height": \(rect.y1 - rect.y0)},
                      "rgb": "\(Data(rgb).base64EncodedString())"
                    }
                """
            )
        }
    }
    if samples.isEmpty { fail("no lines to sample for \(imagePath)") }
    return "{\n  \"samples\": [\n" + samples.joined(separator: ",\n") + "\n  ]\n}\n"
}

// MARK: - Main

let args = Array(CommandLine.arguments.dropFirst())
switch args.first {
case "vision" where args.count == 2:
    print(writeRawPage(recogniseWithVision(imagePath: args[1])), terminator: "")
case "annotate" where args.count == 3:
    print(annotate(imagePath: args[1], rawPath: args[2]), terminator: "")
case "pixels" where args.count >= 3:
    print(pixelSamples(imagePath: args[1], fixturePaths: Array(args.dropFirst(2))), terminator: "")
default:
    fail("usage: fixturegen vision <image> | fixturegen annotate <image> <raw.json> | fixturegen pixels <image> <fixture.json>...")
}
