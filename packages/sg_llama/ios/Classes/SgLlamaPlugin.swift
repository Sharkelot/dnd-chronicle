import Flutter
import UIKit

public class SgLlamaPlugin: NSObject, FlutterPlugin {
  public static func register(with registrar: FlutterPluginRegistrar) {
    let channel = FlutterMethodChannel(name: "sg_llama/methods", binaryMessenger: registrar.messenger())
    let instance = SgLlamaPlugin()
    registrar.addMethodCallDelegate(instance, channel: channel)
  }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    if call.method == "closeAndAwait" { result(nil); return }
    result(FlutterError(code: "unavailable", message: "The iOS llama.cpp build is not configured yet.", details: nil))
  }
}
