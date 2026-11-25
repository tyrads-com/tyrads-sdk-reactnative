import Foundation
import UIKit

struct BlockedUserHandler {

    @discardableResult
    static func handle(responseJSON: [String: Any]?, userId: String, instance: Tyrads) throws -> Bool {
        guard let payload = responseJSON?["data"] as? [String: Any],
              let rawToken = payload["token"] as? String,
              !rawToken.isEmpty else {
            return false
        }

        instance.isBlocked = true
        instance.token = rawToken
        UserDefaults.standard.set(rawToken, forKey: "acmo-tyrads-sdk-token")

        let resolvedUserId = userId.isEmpty
            ? (UserDefaults.standard.string(forKey: "acmo-tyrads-sdk-user-id") ?? "")
            : userId
        instance.publisherUserID = resolvedUserId
        if !resolvedUserId.isEmpty {
            UserDefaults.standard.set(resolvedUserId, forKey: "acmo-tyrads-sdk-user-id")
        }

        instance.newUser = false

        let colors = extractColorsFromToken(rawToken, instance: instance)
        instance.mainColor = colors["mainColor"]
        instance.headerColor = colors["headerColor"]
        instance.premiumColor = colors["premiumColor"]

        instance.initializationContinuation?.resume()
        instance.initializationContinuation = nil

        instance.log("BlockedUserHandler: login successful for blocked user")
        return true
    }

    private static func extractColorsFromToken(_ jwtToken: String, instance: Tyrads) -> [String: String] {
        var headerColor = "#000F1E"
        var mainColor = "#2CB388"
        var premiumColor = "#02B5BE"

        let parts = jwtToken.split(separator: ".")
        guard parts.count >= 2 else { return ["headerColor": headerColor, "mainColor": mainColor, "premiumColor": premiumColor] }

        var base64 = String(parts[1])
        let remainder = base64.count % 4
        if remainder != 0 {
            base64 += String(repeating: "=", count: 4 - remainder)
        }
        base64 = base64.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")

        guard let payloadData = Data(base64Encoded: base64),
              let decoded = try? JSONSerialization.jsonObject(with: payloadData) as? [String: Any],
              let publisherApp = (decoded["data"] as? [String: Any])?["publisherApp"] as? [String: Any] else {
            instance.log("BlockedUserHandler: failed to extract colors from token")
            return ["headerColor": headerColor, "mainColor": mainColor, "premiumColor": premiumColor]
        }

        if let c = publisherApp["mainColor"] as? String { mainColor = c }
        if let c = publisherApp["headerColor"] as? String { headerColor = c }
        if let c = publisherApp["premiumColor"] as? String { premiumColor = c }

        return ["headerColor": headerColor, "mainColor": mainColor, "premiumColor": premiumColor]
    }
}

