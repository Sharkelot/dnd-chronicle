import AVFoundation
import Flutter
import UIKit

@_silgen_name("sg_whisper_version") private func sgWhisperVersion() -> UnsafePointer<CChar>?
@_silgen_name("sg_whisper_symbol_available") private func sgWhisperAvailable() -> Bool
@_silgen_name("sg_whisper_transcribe") private func sgWhisperTranscribe(_ path: UnsafePointer<CChar>, _ pcm: UnsafePointer<Int16>, _ count: UInt) -> UnsafeMutablePointer<CChar>?
@_silgen_name("sg_whisper_free_text") private func sgWhisperFree(_ text: UnsafeMutablePointer<CChar>)

public class SgSttPlugin: NSObject, FlutterPlugin {
  private let queue = DispatchQueue(label: "sg_stt.native")
  public static func register(with registrar: FlutterPluginRegistrar) {
    let channel = FlutterMethodChannel(name: "sg_stt/methods", binaryMessenger: registrar.messenger())
    registrar.addMethodCallDelegate(SgSttPlugin(), channel: channel)
  }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    if call.method == "nativeSmoke" {
      let version = sgWhisperVersion().map(String.init(cString:)) ?? ""
      result(["version": version, "symbol": sgWhisperAvailable()]); return
    }
    if call.method == "closeAndAwait" { queue.sync {}; result(nil); return }
    guard call.method == "transcribe" else { result(FlutterMethodNotImplemented); return }
    guard let args = call.arguments as? [String: String], let model = args["path"], FileManager.default.fileExists(atPath: model),
          let audio = args["audioPath"], FileManager.default.fileExists(atPath: audio) else {
      result(FlutterError(code: "arguments", message: "Model or audio file is missing", details: nil)); return
    }
    queue.async {
      do {
        let pcm = try Self.decode(audio)
        let text: String? = model.withCString { modelPath in
          pcm.withUnsafeBufferPointer { samples in
            guard let base = samples.baseAddress, let output = sgWhisperTranscribe(modelPath, base, UInt(samples.count)) else { return nil }
            defer { sgWhisperFree(output) }
            return String(cString: output)
          }
        }
        DispatchQueue.main.async {
          if let text { result(text) } else { result(FlutterError(code: "whisper", message: "whisper.cpp could not transcribe this segment", details: nil)) }
        }
      } catch { DispatchQueue.main.async { result(FlutterError(code: "whisper", message: error.localizedDescription, details: nil)) } }
    }
  }

  private static func decode(_ path: String) throws -> [Int16] {
    let file = try AVAudioFile(forReading: URL(fileURLWithPath: path))
    guard let input = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length)) else { throw NSError(domain: "sg_stt", code: 1) }
    try file.read(into: input)
    guard let format = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16000, channels: 1, interleaved: false),
          let converter = AVAudioConverter(from: input.format, to: format) else { throw NSError(domain: "sg_stt", code: 2) }
    let capacity = AVAudioFrameCount(ceil(Double(input.frameLength) * 16000 / input.format.sampleRate) + 16)
    guard let output = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: capacity) else { throw NSError(domain: "sg_stt", code: 3) }
    var supplied = false
    var error: NSError?
    let status = converter.convert(to: output, error: &error) { _, flag in
      if supplied { flag.pointee = .noDataNow; return nil }
      supplied = true; flag.pointee = .haveData; return input
    }
    if status == .error { throw error ?? NSError(domain: "sg_stt", code: 4) }
    guard let samples = output.int16ChannelData?[0] else { throw NSError(domain: "sg_stt", code: 5) }
    return Array(UnsafeBufferPointer(start: samples, count: Int(output.frameLength)))
  }
}
