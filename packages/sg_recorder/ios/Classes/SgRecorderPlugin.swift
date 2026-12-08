import AVFoundation
import Flutter
import UIKit

public class SgRecorderPlugin: NSObject, FlutterPlugin, FlutterStreamHandler {
  private var sink: FlutterEventSink?
  private var recorder: AVAudioRecorder?
  private var sessionId = 0
  private var index = 0
  private var elapsed: Int64 = 0
  private var activeSince: Date?
  private var segmentSince = Date()
  private var segmentOffset: Int64 = 0
  private var folder = ""
  private var timer: Timer?

  public static func register(with registrar: FlutterPluginRegistrar) {
    let instance = SgRecorderPlugin()
    let methods = FlutterMethodChannel(name: "sg_recorder/methods", binaryMessenger: registrar.messenger())
    let events = FlutterEventChannel(name: "sg_recorder/segments", binaryMessenger: registrar.messenger())
    registrar.addMethodCallDelegate(instance, channel: methods)
    events.setStreamHandler(instance)
  }
  public func onListen(withArguments arguments: Any?, eventSink events: @escaping FlutterEventSink) -> FlutterError? { sink = events; return nil }
  public func onCancel(withArguments arguments: Any?) -> FlutterError? { sink = nil; return nil }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    do {
      if call.method == "recover" {
        guard let args = call.arguments as? [String: Any], let id = args["sessionId"] as? Int else { result([]); return }
        let directory = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("sessions/\(id)")
        let rows = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil))?.filter { $0.lastPathComponent.hasSuffix(".m4a.json") }.compactMap { url -> [String: Any]? in
          guard let data = try? Data(contentsOf: url) else { return nil }
          return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        } ?? []
        result(rows); return
      }
      switch call.method {
      case "start":
        guard let args = call.arguments as? [String: Any], let id = args["sessionId"] as? Int else { result(FlutterError(code: "args", message: "sessionId required", details: nil)); return }
        if sessionId > 0 && (recorder != nil || activeSince == nil) {
          if sessionId == id && recorder != nil { result(nil); return }
          if sessionId != id { result(FlutterError(code: "active", message: "Stop the active session before starting another", details: nil)); return }
        }
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("sessions/\(id)", isDirectory: true)
        try FileManager.default.createDirectory(at: base, withIntermediateDirectories: true)
        sessionId = id
        index = nextSegmentIndex(in: base)
        elapsed = 0; activeSince = nil
        var values = URLResourceValues(); values.isExcludedFromBackup = true
        var excluded = base; try excluded.setResourceValues(values)
        folder = base.path
        NotificationCenter.default.addObserver(self, selector: #selector(interrupted(_:)), name: AVAudioSession.interruptionNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(routeChanged(_:)), name: AVAudioSession.routeChangeNotification, object: nil)
        try begin(); sendStatus("RECORDING")
      case "pause": pause()
      case "resume": try begin(); sendStatus("RECORDING")
      case "stop": let id = sessionId; finish(); sink?(["type": "status", "sessionId": id, "status": "RECORDED"])
      default: result(FlutterMethodNotImplemented); return
      }
      result(nil)
    } catch { result(FlutterError(code: "recorder", message: error.localizedDescription, details: nil)) }
  }

  private func begin() throws {
    guard recorder == nil else { return }
    try AVAudioSession.sharedInstance().setCategory(.record, mode: .default, options: [.allowBluetooth])
    try AVAudioSession.sharedInstance().setActive(true)
    let url = URL(fileURLWithPath: folder).appendingPathComponent(String(format: "seg_%03d.m4a", index))
    let settings: [String: Any] = [AVFormatIDKey: Int(kAudioFormatMPEG4AAC), AVSampleRateKey: 16000, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32000]
    let audio = try AVAudioRecorder(url: url, settings: settings)
    audio.prepareToRecord()
    var resourceValues = URLResourceValues(); resourceValues.isExcludedFromBackup = true
    var excludedURL = url; try excludedURL.setResourceValues(resourceValues)
    audio.record(forDuration: 600)
    recorder = audio
    let now = Date()
    if activeSince == nil { activeSince = now }
    segmentSince = now
    segmentOffset = elapsed + Int64(now.timeIntervalSince(activeSince!) * 1000)
    timer?.invalidate(); timer = Timer.scheduledTimer(withTimeInterval: 600, repeats: false) { [weak self] _ in self?.rotate() }
  }
  private func nextSegmentIndex(in directory: URL) -> Int {
    let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
    return (files.compactMap { url -> Int? in
      guard url.lastPathComponent.hasPrefix("seg_"), url.pathExtension == "m4a",
            let value = Int(url.deletingPathExtension().lastPathComponent.dropFirst(4)) else { return nil }
      return value
    }.max() ?? -1) + 1
  }
  private func rotate() { guard recorder != nil else { return }; finalizeSegment(); index += 1; try? begin() }
  private func pause() {
    guard recorder != nil else { return }
    let now = Date()
    if let activeSince { elapsed += Int64(now.timeIntervalSince(activeSince) * 1000) }
    self.activeSince = nil
    finalizeSegment(); index += 1
    sendStatus("PAUSED")
  }
  private func finalizeSegment() {
    guard let audio = recorder else { return }
    recorder = nil; timer?.invalidate(); audio.stop()
    let path = audio.url.path
    if ((try? FileManager.default.attributesOfItem(atPath: path)[.size] as? NSNumber)?.intValue ?? 0) > 0 {
      let event: [String: Any] = ["sessionId": sessionId, "index": index, "path": path, "startOffsetMs": segmentOffset, "durationMs": Int64(Date().timeIntervalSince(segmentSince) * 1000)]
      if let data = try? JSONSerialization.data(withJSONObject: event) { try? data.write(to: URL(fileURLWithPath: path + ".json"), options: .atomic) }
      sink?(event)
    } else { try? FileManager.default.removeItem(atPath: path) }
  }
  private func finish() {
    pause()
    NotificationCenter.default.removeObserver(self)
    try? AVAudioSession.sharedInstance().setActive(false)
    sessionId = 0
  }
  private func sendStatus(_ status: String) { sink?(["type": "status", "sessionId": sessionId, "status": status]) }
  @objc private func interrupted(_ note: Notification) {
    if let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt, raw == AVAudioSession.InterruptionType.began.rawValue { pause() }
  }
  @objc private func routeChanged(_ note: Notification) {
    if let raw = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt, raw == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { pause() }
  }
  deinit { timer?.invalidate(); NotificationCenter.default.removeObserver(self) }
}
