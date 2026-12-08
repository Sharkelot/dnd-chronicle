import Flutter
import UIKit

@_silgen_name("sg_llama_version") private func sgLlamaVersion() -> UnsafePointer<CChar>?
@_silgen_name("sg_llama_symbol_available") private func sgLlamaAvailable() -> Bool
@_silgen_name("sg_llama_create") private func sgLlamaCreate(_ path: UnsafePointer<CChar>, _ threads: Int32) -> UnsafeMutableRawPointer?
@_silgen_name("sg_llama_reset") private func sgLlamaReset(_ handle: UnsafeMutableRawPointer?)
@_silgen_name("sg_llama_cancel") private func sgLlamaCancel(_ handle: UnsafeMutableRawPointer?)
@_silgen_name("sg_llama_generate") private func sgLlamaGenerate(_ handle: UnsafeMutableRawPointer?, _ system: UnsafePointer<CChar>, _ prompt: UnsafePointer<CChar>, _ maxTokens: Int32) -> UnsafeMutablePointer<CChar>?
@_silgen_name("sg_llama_free_text") private func sgLlamaFree(_ text: UnsafeMutablePointer<CChar>)
@_silgen_name("sg_llama_close") private func sgLlamaClose(_ handle: UnsafeMutableRawPointer?)

public class SgLlamaPlugin: NSObject, FlutterPlugin {
  private let queue = DispatchQueue(label: "sg_llama.native")
  private let handleLock = NSLock()
  private var handle: UnsafeMutableRawPointer?
  public static func register(with registrar: FlutterPluginRegistrar) {
    let channel = FlutterMethodChannel(name: "sg_llama/methods", binaryMessenger: registrar.messenger())
    let instance = SgLlamaPlugin()
    registrar.addMethodCallDelegate(instance, channel: channel)
  }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    if call.method == "nativeSmoke" { result(["version": sgLlamaVersion().map(String.init(cString:)) ?? "", "symbol": sgLlamaAvailable()]); return }
    if call.method == "cancel" { handleLock.lock(); sgLlamaCancel(handle); handleLock.unlock(); result(nil); return }
    if call.method == "closeAndAwait" {
      handleLock.lock(); sgLlamaCancel(handle); handleLock.unlock()
      queue.async { self.release(); DispatchQueue.main.async { result(nil) } }; return
    }
    guard call.method == "preflight" || call.method == "complete" else { result(FlutterMethodNotImplemented); return }
    guard let args = call.arguments as? [String: Any], let path = args["path"] as? String, !path.isEmpty,
          FileManager.default.fileExists(atPath: path) else { result(FlutterError(code: "arguments", message: "Missing model path", details: nil)); return }
    let system = args["system"] as? String ?? ""
    let prompt = args["prompt"] as? String ?? ""
    let maxTokens = args["maxTokens"] as? Int ?? 768
    guard (1...4096).contains(maxTokens) else { result(FlutterError(code: "arguments", message: "Invalid token limit", details: nil)); return }
    guard call.method != "complete" || (system + prompt).lengthOfBytes(using: .utf8) <= 7000 else {
      result(FlutterError(code: "arguments", message: "Notes input exceeds 7000 bytes", details: nil)); return
    }
    queue.async {
      let output: String? = path.withCString { pathPtr in
        self.handleLock.lock()
        if self.handle == nil { self.handle = sgLlamaCreate(pathPtr, Int32(max(2, min(4, ProcessInfo.processInfo.activeProcessorCount - 2)))) }
        let handle = self.handle
        self.handleLock.unlock()
        guard let handle else { return nil }
        sgLlamaReset(handle)
        return system.withCString { sys in prompt.withCString { promptPtr in
          guard let text = sgLlamaGenerate(handle, sys, promptPtr, Int32(maxTokens)) else { return nil }
          defer { sgLlamaFree(text) }; return String(cString: text)
        } }
      }
      DispatchQueue.main.async {
        if let output, !output.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { result(output) }
        else { result(FlutterError(code: "llama", message: "Local model could not generate text", details: nil)) }
      }
    }
  }

  private func release() { handleLock.lock(); sgLlamaClose(handle); handle = nil; handleLock.unlock() }
  public func detachFromEngine(for registrar: FlutterPluginRegistrar) { queue.async { self.release() } }
}
