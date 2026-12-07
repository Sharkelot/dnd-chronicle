import Flutter
import UIKit

public class SgSttPlugin: NSObject, FlutterPlugin {
  public static func register(with registrar: FlutterPluginRegistrar) {
    let channel = FlutterMethodChannel(name: "sg_stt/methods", binaryMessenger: registrar.messenger())
    registrar.addMethodCallDelegate(SgSttPlugin(), channel: channel)
  }

  public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
    if call.method == "closeAndAwait" { result(nil); return }
    result(FlutterError(code: "unavailable", message: "The iOS whisper.cpp build is not configured yet.", details: nil))
  }
}
