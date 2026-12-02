import Foundation
import Network

/// Android 617082c3 CameraConnectionPresentation.kt. Presentation history must
/// never choose a protocol transport or manufacture a connected camera session.
enum CameraPresentationMode: String, CaseIterable, Sendable {
    case usb = "USB", ap = "AP", sta = "STA"

    static let preferenceKey = "last_connection_mode"

    static func resolve(transport: CameraConnectionMode?, isSTA: Bool,
                        remembered: Self?, wireless: WirelessMode) -> Self {
        switch transport {
        case .usb: return .usb
        case .wifi: return isSTA ? .sta : .ap
        case nil: return remembered ?? (wireless == .sta ? .sta : .ap)
        }
    }

    init(isUSB: Bool, wirelessMode: WirelessMode?) {
        self = isUSB ? .usb : (wirelessMode == .sta ? .sta : .ap)
    }

    var disconnectedTitle: String { self == .usb ? "usb_connection_lost" : "connection_lost" }
    var disconnectedHint: String {
        switch self {
        case .usb: return "reconnect_camera_usb"
        case .ap: return "connect_camera_wifi"
        case .sta: return "reconnect_camera_sta"
        }
    }
    var disconnectedAction: String? {
        switch self {
        // User-approved iOS difference (2026-10-20): remove settings jumps.
        case .usb, .ap: return nil
        case .sta: return "reconnect_camera"
        }
    }

    func canRetrySTA(connected: Bool) -> Bool { self == .sta && !connected }
}

/// Shared mirror of Android `PtpConstants.translateResponse`, used by catalog,
/// download, and connection error paths so raw enum bridges never leak to users.
enum PTPResponseTranslator {
    static func message(for code: UInt16) -> String {
        let key: String?
        switch code {
        case 0x2003: key = "ptp_session_not_open"
        case 0x2005, 0x200A: key = "ptp_operation_not_supported"
        case 0x2006, 0x201D: key = "ptp_invalid_parameter"
        case 0x2009: key = "ptp_object_not_exist"
        case 0x200B, 0x2014: key = "ptp_incompatible_spec"
        case 0x200C: key = "ptp_storage_full"
        case 0x200D, 0x200E: key = "ptp_file_protected"
        case 0x2013, 0xA802: key = "ptp_storage_unavailable"
        case 0x2015: key = "ptp_no_object"
        case 0x2019: key = "ptp_device_busy"
        case 0x201A: key = "ptp_no_parent"
        case 0x201E: key = "ptp_session_already_open"
        case 0x201F: key = "ptp_transfer_cancelled"
        case 0xA801: key = "ptp_firmware_error"
        default: key = nil
        }
        if let key { return AppLocalized.resource(key) }
        let fallback: String
        switch code & 0xFF00 {
        case 0x2000: fallback = "ptp_general_error"
        case 0xA000: fallback = "ptp_device_error"
        case 0xA800: fallback = "ptp_firmware_error_code"
        default: fallback = "ptp_unknown_error"
        }
        return AppLocalized.formattedResource(fallback, ["%1$s": String(code, radix: 16).uppercased()])
    }
}

/// Structured user-facing camera failure used by empty/error placeholders and
/// compact status banners. Never surfaces Foundation's raw Swift-enum bridge
/// (`The operation couldn't be completed. (ZTransfer.PTPSessionError error 1.)`).
struct CameraUserFailure: Equatable, Sendable {
    let isDisconnected: Bool
    let title: String
    let message: String
    let code: String?

    var formattedCode: String? {
        guard let code, !code.isEmpty else { return nil }
        return AppLocalized.formattedResource("camera_error_code_format", ["%1$s": code])
    }

    var compactMessage: String {
        guard let code, !code.isEmpty else { return message }
        if message.contains(code) { return message }
        return "\(message) (\(code))"
    }
}

enum CameraErrorPresentation {
    static func isTransportLoss(_ error: Error) -> Bool {
        let cause = (error as? STAConnectionFailure)?.cause ?? error
        switch cause {
        case CameraRepositoryError.transportLost,
             CameraTransportError.disconnected,
             CameraTransportError.unavailable,
             CameraTransportError.timeout,
             PTPSessionError.invalidated,
             PTPSessionError.timeout,
             PTPSessionError.invalidResponse,
             PTPSessionError.unexpectedResponseType,
             is PTPCodecError,
             is PTPIPCodecError:
            return true
        case let nwError as NWError:
            switch nwError {
            case .posix, .dns, .tls: return true
            @unknown default: return false
            }
        case let url as URLError:
            return [.timedOut, .networkConnectionLost, .cannotConnectToHost,
                    .notConnectedToInternet, .cannotFindHost, .dnsLookupFailed].contains(url.code)
        default:
            let ns = cause as NSError
            if ns.domain == NSPOSIXErrorDomain {
                let transportCodes: Set<Int32> = [
                    ECONNRESET, ECONNABORTED, EPIPE, ENETDOWN, ENETUNREACH,
                    EHOSTUNREACH, ETIMEDOUT, ENOTCONN, ECONNREFUSED, ESHUTDOWN,
                ]
                if transportCodes.contains(Int32(ns.code)) { return true }
            }
            return false
        }
    }

    static func classify(_ error: Error, mode: CameraPresentationMode) -> CameraUserFailure {
        let failure = error as? STAConnectionFailure
        let cause = failure?.cause ?? error

        if isTransportLoss(cause) {
            return CameraUserFailure(
                isDisconnected: true,
                title: AppLocalized.resource(mode.disconnectedTitle),
                message: AppLocalized.resource(mode.disconnectedHint),
                code: nil
            )
        }

        switch cause {
        case PTPSessionError.responseCode(let code):
            return classifyPTPResponse(code, mode: mode)
        case CameraTransportError.permissionDenied:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("connection_failed_short"),
                message: AppLocalized.resource("usb_permission_required"),
                code: nil
            )
        case CameraTransportError.protocolError(let detail):
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: AppLocalized.resource("error_camera_metadata_unavailable"),
                code: extractCompactCode(from: detail)
            )
        case CameraRepositoryError.invalidDataset:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: AppLocalized.resource("error_camera_metadata_unavailable"),
                code: nil
            )
        case let staError as STAConnectionError:
            return classifySTAError(staError, knownCamera: failure?.knownCamera == true, mode: mode)
        case is STAPairingCompleted:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("connection_failed_short"),
                message: AppLocalized.resource("sta_pairing_incomplete"),
                code: nil
            )
        case let localized as LocalizedError where localized.errorDescription?.isEmpty == false:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: localized.errorDescription ?? AppLocalized.resource("error_camera_metadata_unavailable"),
                code: nil
            )
        default:
            let ns = cause as NSError
            let compactCode = compactNSErrorCode(ns)
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: AppLocalized.resource("error_camera_metadata_unavailable"),
                code: compactCode
            )
        }
    }

    private static func classifyPTPResponse(_ code: UInt16, mode: CameraPresentationMode) -> CameraUserFailure {
        let hex = String(format: "PTP 0x%04X", code)
        let translated = PTPResponseTranslator.message(for: code)
        switch code {
        case 0x2019:
            return CameraUserFailure(
                isDisconnected: false,
                title: translated,
                message: AppLocalized.resource("camera_error_busy_hint"),
                code: hex
            )
        case 0x2013, 0xA802:
            return CameraUserFailure(
                isDisconnected: false,
                title: translated,
                message: AppLocalized.resource("camera_error_storage_hint"),
                code: hex
            )
        case 0x2005, 0x200A:
            return CameraUserFailure(
                isDisconnected: false,
                title: translated,
                message: AppLocalized.resource("camera_error_rejected_hint"),
                code: hex
            )
        case 0x2003:
            return CameraUserFailure(
                isDisconnected: false,
                title: translated,
                message: AppLocalized.resource(mode.disconnectedHint),
                code: hex
            )
        default:
            let includesHex = translated.contains(String(format: "0x%04X", code))
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: translated,
                code: includesHex ? nil : hex
            )
        }
    }

    private static func classifySTAError(_ error: STAConnectionError, knownCamera: Bool,
                                         mode: CameraPresentationMode) -> CameraUserFailure {
        switch error {
        case .cameraRefused:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("error_camera_refused"),
                message: AppLocalized.resource(knownCamera ? "sta_camera_refused_retrying" : "sta_camera_refused_repair"),
                code: nil
            )
        case .pairingRequired, .pairingNotConfirmed:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("connection_failed_short"),
                message: AppLocalized.resource("sta_camera_refused_repair"),
                code: nil
            )
        case .noMedia:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("connection_failed_short"),
                message: AppLocalized.resource("sta_camera_no_media"),
                code: nil
            )
        case .notFound, .unexpectedResponder:
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("connection_failed_short"),
                message: AppLocalized.resource("sta_camera_not_found"),
                code: nil
            )
        case .albumUnavailable(let response), .initializationFailed(let response),
             .pairingQueryFailed(let response), .pairingResultFailed(let response):
            return CameraUserFailure(
                isDisconnected: false,
                title: AppLocalized.resource("camera_rejected_response"),
                message: PTPResponseTranslator.message(for: response),
                code: String(format: "0x%04X", response)
            )
        }
    }

    private static func extractCompactCode(from detail: String) -> String? {
        if let range = detail.range(of: #"ImageCaptureCore \((-?\d+)\)"#, options: .regularExpression) {
            let digits = detail[range].filter { $0 == "-" || $0.isNumber }
            if !digits.isEmpty { return "IC \(digits)" }
        }
        return nil
    }

    private static func compactNSErrorCode(_ error: NSError) -> String? {
        // Never surface Swift's synthesized ZTransfer.*Error domain or raw bridge numbers.
        if error.domain.hasPrefix("ZTransfer.") { return nil }
        if error.domain == NSPOSIXErrorDomain { return "POSIX \(error.code)" }
        if error.domain == NSURLErrorDomain { return "NET \(error.code)" }
        if error.domain == "com.apple.ImageCaptureCore" { return "IC \(error.code)" }
        return nil
    }
}
