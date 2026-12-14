import AppKit
import Sparkle
import UserNotifications
import WebKit

@MainActor
final class Client: NSObject, NSApplicationDelegate, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler, WKDownloadDelegate, UNUserNotificationCenterDelegate {
    private var window: NSWindow!
    private var web: WKWebView!
    private var server: URL?
    private var updater: SPUStandardUpdaterController?
    private var downloadDestinations: [ObjectIdentifier: URL] = [:]
    private var pendingNotificationTarget: [String: String]?
    private let smokeURL: URL? = {
        let arguments = CommandLine.arguments
        guard arguments.count == 3, arguments[1] == "--fixture",
              let url = URL(string: arguments[2]), url.scheme == "http",
              url.host == "127.0.0.1", url.port != nil else { return nil }
        return url
    }()
    private var updatesEnabled: Bool {
        smokeURL != nil || Bundle.main.object(forInfoDictionaryKey: "OpenMausBotReleaseVersion") != nil
    }
    private var clientVersion: String {
        (Bundle.main.object(forInfoDictionaryKey: "OpenMausBotReleaseVersion") as? String)
            ?? (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String)
            ?? "0.1.0"
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        if updatesEnabled && smokeURL == nil {
            updater = SPUStandardUpdaterController(startingUpdater: true, updaterDelegate: nil, userDriverDelegate: nil)
        }
        if smokeURL == nil, Bundle.main.bundleIdentifier != nil {
            UNUserNotificationCenter.current().delegate = self
        }
        installMenu()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = smokeURL == nil ? .default() : .nonPersistent()
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        let controller = configuration.userContentController
        if updatesEnabled {
            controller.add(self, name: "checkForOpenMausBotClientUpdates")
        }
        for name in [
            "ogbOpenExternal", "ogbCopyText", "ogbConfirm", "ogbSetUnreadCount",
            "ogbNotifyShow", "ogbNotifyStatus", "ogbNotifyTest", "ogbNotifySettings", "ogbNotifyReady",
        ] {
            controller.add(self, name: name)
        }
        controller.addUserScript(WKUserScript(
            source: Self.bridgeScript(version: clientVersion),
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        ))
        web = WKWebView(frame: .zero, configuration: configuration)
        web.navigationDelegate = self
        web.uiDelegate = self
        web.allowsBackForwardNavigationGestures = false

        window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 1120, height: 760),
                          styleMask: [.titled, .closable, .miniaturizable, .resizable],
                          backing: .buffered, defer: false)
        window.title = "OpenMausBot Client"
        window.minSize = NSSize(width: 360, height: 460)
        if smokeURL == nil {
            window.setFrameAutosaveName("OpenMausBotClientMainWindow")
        }
        window.contentView = web
        if smokeURL != nil || UserDefaults.standard.string(forKey: "NSWindow Frame OpenMausBotClientMainWindow") == nil {
            window.center()
        }
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)

        if let url = smokeURL ?? Self.address(UserDefaults.standard.string(forKey: "serverURL")) {
            connect(url)
        } else {
            chooseServer()
        }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }

    private func installMenu() {
        let root = NSMenu()
        let appItem = NSMenuItem()
        let appMenu = NSMenu()
        if updatesEnabled {
            let check = appMenu.addItem(withTitle: "Check for Updates…",
                                        action: #selector(requestUpdateCheck), keyEquivalent: "")
            check.target = self
            appMenu.addItem(.separator())
        }
        appMenu.addItem(withTitle: "Quit OpenMausBot Client", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        appItem.submenu = appMenu
        root.addItem(appItem)

        let edit = NSMenuItem()
        edit.submenu = NSMenu(title: "Edit")
        for (title, action, key) in [
            ("Undo", "undo:", "z"), ("Redo", "redo:", "Z"),
            ("Cut", "cut:", "x"), ("Copy", "copy:", "c"),
            ("Paste", "paste:", "v"), ("Select All", "selectAll:", "a")
        ] {
            edit.submenu?.addItem(withTitle: title, action: Selector(action), keyEquivalent: key)
        }
        root.addItem(edit)

        let viewItem = NSMenuItem()
        let viewMenu = NSMenu(title: "View")
        let fullScreen = viewMenu.addItem(withTitle: "Enter Full Screen",
                                          action: #selector(NSWindow.toggleFullScreen(_:)), keyEquivalent: "f")
        fullScreen.keyEquivalentModifierMask = [.command, .control]
        viewItem.submenu = viewMenu
        root.addItem(viewItem)

        let connectionItem = NSMenuItem()
        let connection = NSMenu(title: "Server")
        connectionItem.submenu = connection
        let change = connection.addItem(withTitle: "Change Server…", action: #selector(chooseServer), keyEquivalent: ",")
        let reload = connection.addItem(withTitle: "Reconnect", action: #selector(reconnect), keyEquivalent: "r")
        change.target = self
        reload.target = self
        root.addItem(connectionItem)

        let windowItem = NSMenuItem()
        let windowMenu = NSMenu(title: "Window")
        windowMenu.addItem(withTitle: "Minimize", action: #selector(NSWindow.performMiniaturize(_:)), keyEquivalent: "m")
        windowMenu.addItem(withTitle: "Zoom", action: #selector(NSWindow.performZoom(_:)), keyEquivalent: "")
        windowMenu.addItem(withTitle: "Close", action: #selector(NSWindow.performClose(_:)), keyEquivalent: "w")
        windowItem.submenu = windowMenu
        root.addItem(windowItem)
        NSApp.windowsMenu = windowMenu
        NSApp.mainMenu = root
    }

    @objc private func requestUpdateCheck() {
        if smokeURL != nil {
            print("Verified the Mac update menu against the isolated client fixture")
            exit(0)
        }
        updater?.checkForUpdates(nil)
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.frameInfo.isMainFrame,
              let origin = message.frameInfo.request.url, sameServer(origin) else { return }

        if message.name == "checkForOpenMausBotClientUpdates" {
            requestUpdateCheck()
            return
        }
        if message.name == "ogbSetUnreadCount" {
            let raw = (message.body as? NSNumber)?.intValue ?? 0
            NSApp.dockTile.badgeLabel = raw > 0 ? String(raw) : nil
            return
        }
        if message.name == "ogbNotifyReady" {
            if let pending = pendingNotificationTarget {
                pendingNotificationTarget = nil
                dispatchNotificationOpen(pending)
            }
            return
        }

        guard let payload = message.body as? [String: Any],
              let id = payload["id"] as? String else { return }

        switch message.name {
        case "ogbOpenExternal":
            guard let raw = payload["url"] as? String,
                  let parsed = URL(string: raw),
                  let safe = Self.safeExternalURL(parsed) else {
                resolveBridge(id: id, value: false)
                return
            }
            resolveBridge(id: id, value: NSWorkspace.shared.open(safe))

        case "ogbCopyText":
            guard let text = payload["text"] as? String else {
                resolveBridge(id: id, value: false)
                return
            }
            let board = NSPasteboard.general
            board.clearContents()
            resolveBridge(id: id, value: board.setString(text, forType: .string))

        case "ogbConfirm":
            let text = (payload["message"] as? String) ?? ""
            let alert = NSAlert()
            alert.messageText = text
            alert.addButton(withTitle: "OK")
            alert.addButton(withTitle: "Cancel")
            alert.beginSheetModal(for: window) { response in
                self.resolveBridge(id: id, value: response == .alertFirstButtonReturn)
            }

        case "ogbNotifyStatus":
            readNotificationStatus { status in
                self.resolveBridge(id: id, value: status)
            }

        case "ogbNotifyShow":
            showDesktopNotification(payload: payload) { shown in
                self.resolveBridge(id: id, value: shown)
            }

        case "ogbNotifyTest":
            testDesktopNotification(payload: payload) { outcome in
                self.resolveBridge(id: id, value: outcome)
            }

        case "ogbNotifySettings":
            let target = URL(string: "x-apple.systempreferences:com.apple.Notifications-Settings.extension?id=com.openmausbot.client.ayush")!
            resolveBridge(id: id, value: NSWorkspace.shared.open(target))

        default:
            break
        }
    }

    private func resolveBridge(id: String, value: Any) {
        guard let data = try? JSONSerialization.data(withJSONObject: ["id": id, "value": value]),
              let json = String(data: data, encoding: .utf8) else { return }
        web.evaluateJavaScript("window.__ogbMacResolve && window.__ogbMacResolve(\(json))", completionHandler: nil)
    }

    private func dispatchNotificationOpen(_ target: [String: String]) {
        guard let data = try? JSONSerialization.data(withJSONObject: target),
              let json = String(data: data, encoding: .utf8) else { return }
        web.evaluateJavaScript("window.__ogbMacNotifyOpen && window.__ogbMacNotifyOpen(\(json))", completionHandler: nil)
    }

    private func readNotificationStatus(completion: @escaping ([String: Any]) -> Void) {
        guard smokeURL == nil, Bundle.main.bundleIdentifier != nil else {
            completion(["state": "unasked", "settings": false])
            return
        }
        UNUserNotificationCenter.current().getNotificationSettings { settings in
            let state: String
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                state = "on"
            case .denied:
                state = "blocked"
            case .notDetermined:
                state = "unasked"
            @unknown default:
                state = "unasked"
            }
            Task { @MainActor in
                completion(["state": state, "settings": true])
            }
        }
    }

    private static func validNotificationId(_ value: Any?) -> String? {
        guard let raw = value as? String, !raw.isEmpty, raw.count <= 128,
              raw.range(of: #"^[\w-]+$"#, options: .regularExpression) != nil else { return nil }
        return raw
    }

    private func showDesktopNotification(payload: [String: Any], completion: @escaping (Bool) -> Void) {
        guard smokeURL == nil, Bundle.main.bundleIdentifier != nil,
              let title = payload["title"] as? String, !title.isEmpty,
              let botId = Self.validNotificationId(payload["botId"]),
              let threadId = Self.validNotificationId(payload["threadId"]) else {
            completion(false)
            return
        }
        let body = String(((payload["body"] as? String) ?? "").prefix(1024))
        let tag = String(((payload["tag"] as? String) ?? threadId).prefix(128))
        let silent = (payload["silent"] as? Bool) == true
        deliverNotification(
            identifier: tag,
            title: String(title.prefix(1024)),
            body: body,
            silent: silent,
            userInfo: ["botId": botId, "threadId": threadId]
        ) { error in
            completion(error == nil)
        }
    }

    private func testDesktopNotification(payload: [String: Any], completion: @escaping ([String: Any]) -> Void) {
        guard smokeURL == nil, Bundle.main.bundleIdentifier != nil,
              let title = payload["title"] as? String, !title.isEmpty else {
            readNotificationStatus(completion: completion)
            return
        }
        let body = String(((payload["body"] as? String) ?? "").prefix(1024))
        let silent = (payload["silent"] as? Bool) == true
        deliverNotification(
            identifier: "openmausbot-test-\(UUID().uuidString)",
            title: String(title.prefix(1024)),
            body: body,
            silent: silent,
            userInfo: [:]
        ) { error in
            self.readNotificationStatus { status in
                var result = status
                if let error {
                    result["tested"] = "failed"
                    result["detail"] = String(error.localizedDescription.prefix(300))
                } else {
                    result["tested"] = "shown"
                }
                completion(result)
            }
        }
    }

    private func deliverNotification(identifier: String, title: String, body: String, silent: Bool,
                                     userInfo: [AnyHashable: Any], completion: @escaping (Error?) -> Void) {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            let post = {
                let content = UNMutableNotificationContent()
                content.title = title
                content.body = body
                content.threadIdentifier = identifier
                content.userInfo = userInfo
                if !silent {
                    content.sound = .default
                }
                let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
                center.add(request) { error in
                    Task { @MainActor in completion(error) }
                }
            }
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                post()
            case .notDetermined:
                center.requestAuthorization(options: [.alert, .sound, .badge]) { granted, error in
                    if granted && error == nil {
                        post()
                    } else {
                        Task { @MainActor in
                            completion(error ?? NSError(domain: "OpenMausBotClient", code: 1,
                                                        userInfo: [NSLocalizedDescriptionKey: "Notifications were not allowed."]))
                        }
                    }
                }
            case .denied:
                Task { @MainActor in
                    completion(NSError(domain: "OpenMausBotClient", code: 2,
                                       userInfo: [NSLocalizedDescriptionKey: "Notifications are off in System Settings."]))
                }
            @unknown default:
                Task { @MainActor in
                    completion(NSError(domain: "OpenMausBotClient", code: 3,
                                       userInfo: [NSLocalizedDescriptionKey: "Notifications are unavailable."]))
                }
            }
        }
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                            withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound, .list])
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                            withCompletionHandler completionHandler: @escaping () -> Void) {
        let userInfo = response.notification.request.content.userInfo
        let botId = userInfo["botId"] as? String
        let threadId = userInfo["threadId"] as? String
        Task { @MainActor in
            self.handleNotificationClick(botId: botId, threadId: threadId)
        }
        completionHandler()
    }

    private func handleNotificationClick(botId: String?, threadId: String?) {
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        guard let botId, let threadId else { return }
        let target = ["botId": botId, "threadId": threadId]
        pendingNotificationTarget = target
        dispatchNotificationOpen(target)
    }

    private static func address(_ value: String?) -> URL? {
        guard let value, var parts = URLComponents(string: value.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "https", let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
              parts.path.isEmpty || parts.path == "/" else { return nil }
        parts.path = "/"
        return parts.url
    }

    private static func safeExternalURL(_ url: URL) -> URL? {
        guard let scheme = url.scheme?.lowercased() else { return nil }
        if scheme == "https" || scheme == "http" {
            guard url.host != nil, url.user == nil, url.password == nil else { return nil }
            return url
        }
        if scheme == "mailto" || scheme == "obsidian" {
            return url
        }
        return nil
    }

    private static func bridgeScript(version: String) -> String {
        let escapedVersion: String
        if let data = try? JSONSerialization.data(withJSONObject: [version]),
           let json = String(data: data, encoding: .utf8),
           json.count >= 2 {
            escapedVersion = String(json.dropFirst().dropLast())
        } else {
            escapedVersion = "\"0.1.0\""
        }
        return """
        (() => {
          if (window.ogb) return;
          const handlers = window.webkit && window.webkit.messageHandlers;
          if (!handlers) return;
          const pending = new Map();
          const openListeners = new Set();
          let nextId = 1;
          window.__ogbMacResolve = (payload) => {
            if (!payload || !pending.has(payload.id)) return;
            const resolve = pending.get(payload.id);
            pending.delete(payload.id);
            resolve(payload.value);
          };
          window.__ogbMacNotifyOpen = (target) => {
            for (const listener of openListeners) {
              try { listener(target); } catch {}
            }
          };
          const callNative = (channel, body, fallback) => {
            const target = handlers[channel];
            if (!target || typeof target.postMessage !== "function") return Promise.resolve(fallback);
            const id = String(nextId++);
            return new Promise((resolve) => {
              pending.set(id, resolve);
              try {
                target.postMessage({ ...(body || {}), id });
              } catch {
                pending.delete(id);
                resolve(fallback);
              }
            });
          };
          const capabilities = {
            host: { platform: "darwin", label: "macOS", session: "unknown", packaged: false },
            windowChrome: "native",
            screenPreview: { available: false, interaction: "none", reasonCode: "desktop-app-required" },
            dictation: { available: false, engine: "none", onDevice: false, reasonCode: "desktop-app-required" },
            localComputer: { available: false, support: "unsupported", enabled: false, status: "unavailable", reasonCode: "desktop-app-required" },
          };
          window.ogb = {
            platform: "darwin",
            thinClient: true,
            app: { version: \(escapedVersion), ownPage: false },
            getCapabilities: () => Promise.resolve(capabilities),
            onCapabilitiesChanged: () => () => {},
            openExternal: (url) => callNative("ogbOpenExternal", { url: String(url ?? "") }, false),
            copyText: (text) => callNative("ogbCopyText", { text: String(text ?? "") }, false),
            confirm: (message) => callNative("ogbConfirm", { message: String(message ?? "") }, false),
            setUnreadCount: (count) => {
              const target = handlers.ogbSetUnreadCount;
              if (target && typeof target.postMessage === "function") {
                target.postMessage(Number(count) || 0);
              }
            },
            desktopNotifications: {
              show: (note) => callNative("ogbNotifyShow", note && typeof note === "object" ? note : {}, false),
              status: () => callNative("ogbNotifyStatus", {}, null),
              test: (note) => callNative("ogbNotifyTest", note && typeof note === "object" ? note : {}, null),
              openSettings: () => callNative("ogbNotifySettings", {}, false),
              onOpen: (cb) => {
                if (typeof cb !== "function") return () => {};
                openListeners.add(cb);
                const ready = handlers.ogbNotifyReady;
                if (ready && typeof ready.postMessage === "function") ready.postMessage(null);
                return () => openListeners.delete(cb);
              },
            },
          };
        })();
        """
    }

    @objc private func chooseServer() {
        let alert = NSAlert()
        alert.messageText = "Connect to OpenMausBot"
        alert.informativeText = "Enter the HTTPS address of your server."
        let address = NSTextField(frame: NSRect(x: 0, y: 0, width: 320, height: 26))
        address.placeholderString = "https://server.example.com"
        address.stringValue = server?.absoluteString ?? ""
        alert.accessoryView = address
        alert.addButton(withTitle: "Connect")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = address
        alert.beginSheetModal(for: window) { response in
            guard response == .alertFirstButtonReturn else { return }
            guard let url = Self.address(address.stringValue) else {
                self.showFailure("Enter a server address beginning with https://.")
                return
            }
            UserDefaults.standard.set(url.absoluteString, forKey: "serverURL")
            self.connect(url)
        }
    }

    @objc private func reconnect() {
        if let server { connect(server) } else { chooseServer() }
    }

    private func connect(_ url: URL) {
        server = url
        web.load(URLRequest(url: url))
    }

    private func sameServer(_ url: URL) -> Bool {
        func port(_ value: URL) -> Int { value.port ?? (value.scheme == "https" ? 443 : 80) }
        guard let server else { return false }
        return url.scheme == server.scheme &&
            url.host?.lowercased() == server.host?.lowercased() &&
            port(url) == port(server)
    }

    func webView(_ view: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = action.request.url else { decisionHandler(.cancel); return }
        if sameServer(url) || action.targetFrame?.isMainFrame == false {
            decisionHandler(.allow)
        } else {
            decisionHandler(.cancel)
            if action.navigationType == .linkActivated, let safe = Self.safeExternalURL(url) {
                NSWorkspace.shared.open(safe)
            }
        }
    }

    func webView(_ view: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        decisionHandler(navigationResponse.canShowMIMEType ? .allow : .download)
    }

    func webView(_ view: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {
        download.delegate = self
    }

    func webView(_ view: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {
        download.delegate = self
    }

    func webView(_ view: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let url = action.request.url {
            if sameServer(url) {
                web.load(action.request)
            } else if let safe = Self.safeExternalURL(url) {
                NSWorkspace.shared.open(safe)
            }
        }
        return nil
    }

    func webView(_ view: WKWebView, runOpenPanelWith parameters: WKOpenPanelParameters,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping ([URL]?) -> Void) {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = parameters.allowsMultipleSelection
        panel.canChooseDirectories = parameters.allowsDirectories
        panel.canChooseFiles = !parameters.allowsDirectories
        panel.beginSheetModal(for: window) { response in
            completionHandler(response == .OK ? panel.urls : nil)
        }
    }

    func webView(_ view: WKWebView, runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
        let alert = NSAlert()
        alert.messageText = message
        alert.addButton(withTitle: "OK")
        alert.beginSheetModal(for: window) { _ in completionHandler() }
    }

    func webView(_ view: WKWebView, runJavaScriptConfirmPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
        let alert = NSAlert()
        alert.messageText = message
        alert.addButton(withTitle: "OK")
        alert.addButton(withTitle: "Cancel")
        alert.beginSheetModal(for: window) { response in
            completionHandler(response == .alertFirstButtonReturn)
        }
    }

    func webView(_ view: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String,
                 defaultText: String?, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping (String?) -> Void) {
        let alert = NSAlert()
        alert.messageText = prompt
        let input = NSTextField(frame: NSRect(x: 0, y: 0, width: 320, height: 24))
        input.stringValue = defaultText ?? ""
        alert.accessoryView = input
        alert.addButton(withTitle: "OK")
        alert.addButton(withTitle: "Cancel")
        alert.window.initialFirstResponder = input
        alert.beginSheetModal(for: window) { response in
            completionHandler(response == .alertFirstButtonReturn ? input.stringValue : nil)
        }
    }

    func webView(_ view: WKWebView, decideMediaCapturePermissionsFor origin: WKSecurityOrigin,
                 initiatedBy frame: WKFrameInfo, type: WKMediaCaptureType,
                 decisionHandler: @escaping (WKPermissionDecision) -> Void) {
        guard frame.isMainFrame, let server else { decisionHandler(.deny); return }
        let originPort = origin.port == 0 ? (origin.`protocol`.lowercased() == "https" ? 443 : 80) : origin.port
        let serverPort = server.port ?? (server.scheme?.lowercased() == "https" ? 443 : 80)
        let matches = origin.`protocol`.lowercased() == server.scheme?.lowercased() &&
            origin.host.lowercased() == server.host?.lowercased() &&
            originPort == serverPort
        decisionHandler(matches ? .grant : .deny)
    }

    private static func uniqueDownloadURL(in directory: URL, filename: String) -> URL {
        let files = FileManager.default
        let base = (filename as NSString).deletingPathExtension
        let ext = (filename as NSString).pathExtension
        var candidate = directory.appendingPathComponent(filename)
        var suffix = 2
        while files.fileExists(atPath: candidate.path) {
            let next = ext.isEmpty ? "\(base) (\(suffix))" : "\(base) (\(suffix)).\(ext)"
            candidate = directory.appendingPathComponent(next)
            suffix += 1
        }
        return candidate
    }

    func download(_ download: WKDownload, decideDestinationUsing response: URLResponse,
                  suggestedFilename: String, completionHandler: @escaping (URL?) -> Void) {
        guard let downloadsDir = try? FileManager.default.url(for: .downloadsDirectory, in: .userDomainMask,
                                                            appropriateFor: nil, create: true) else {
            completionHandler(nil)
            return
        }
        let rawName = (suggestedFilename as NSString).lastPathComponent
        let safeName = rawName.isEmpty || rawName == "." || rawName == ".." ? "download" : rawName
        let destination = Self.uniqueDownloadURL(in: downloadsDir, filename: safeName)
        downloadDestinations[ObjectIdentifier(download)] = destination
        completionHandler(destination)
    }

    func downloadDidFinish(_ download: WKDownload) {
        if let url = downloadDestinations.removeValue(forKey: ObjectIdentifier(download)) {
            NSWorkspace.shared.activateFileViewerSelecting([url])
        }
    }

    func download(_ download: WKDownload, didFailWithError error: Error, resumeData: Data?) {
        downloadDestinations.removeValue(forKey: ObjectIdentifier(download))
        let nsError = error as NSError
        if nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled { return }
        let alert = NSAlert()
        alert.messageText = "Download failed"
        alert.informativeText = error.localizedDescription
        alert.beginSheetModal(for: window, completionHandler: nil)
    }

    func webView(_ view: WKWebView, didFinish navigation: WKNavigation!) {
        guard smokeURL != nil else { return }
        view.evaluateJavaScript("""
            (() => {
                if (document.title !== "OpenMausBot client fixture") return "Unexpected fixture page";
                if (!window.isSecureContext) return "Fixture is not a secure context";
                if (typeof navigator.mediaDevices?.getUserMedia !== "function") return "Microphone capture API is unavailable";
                if (typeof window.webkit?.messageHandlers?.checkForOpenMausBotClientUpdates?.postMessage !== "function")
                    return "Help can’t reach the Mac updater";
                if (window.ogb?.platform !== "darwin") return "Desktop platform bridge is unavailable";
                if (window.ogb?.thinClient !== true) return "Thin client flag is unavailable";
                if (window.ogb?.app?.ownPage !== false) return "Client bridge did not report remote server page";
                if (typeof window.ogb?.openExternal !== "function") return "External link bridge is unavailable";
                if (typeof window.ogb?.copyText !== "function") return "Clipboard bridge is unavailable";
                if (typeof window.ogb?.confirm !== "function") return "Confirm bridge is unavailable";
                if (typeof window.ogb?.setUnreadCount !== "function") return "Dock badge bridge is unavailable";
                if (typeof window.ogb?.getCapabilities !== "function") return "Capabilities bridge is unavailable";
                if (typeof window.ogb?.desktopNotifications?.status !== "function") return "Notifications bridge is unavailable";
                return "";
            })()
            """) { result, error in
            guard error == nil, let failure = result as? String, failure.isEmpty else {
                let detail = error?.localizedDescription ?? (result as? String) ?? "Unexpected fixture result"
                FileHandle.standardError.write(Data("\(detail)\n".utf8))
                exit(1)
            }
            guard let item = NSApp.mainMenu?.items.first?.submenu?.item(withTitle: "Check for Updates…"),
                  let action = item.action, NSApp.sendAction(action, to: item.target, from: item) else {
                FileHandle.standardError.write(Data("Check for Updates menu item is unavailable\n".utf8))
                exit(1)
            }
        }
    }

    func webView(_ view: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if (error as? URLError)?.code == .cancelled { return }
        if smokeURL != nil {
            FileHandle.standardError.write(Data("\(error.localizedDescription)\n".utf8))
            exit(1)
        }
        showFailure(error.localizedDescription)
    }

    private func showFailure(_ detail: String) {
        let alert = NSAlert()
        alert.messageText = "Couldn’t connect to OpenMausBot"
        alert.informativeText = detail
        alert.addButton(withTitle: "Try Again")
        alert.addButton(withTitle: "Change Server…")
        alert.addButton(withTitle: "Cancel")
        alert.beginSheetModal(for: window) { response in
            if response == .alertFirstButtonReturn { self.reconnect() }
            if response == .alertSecondButtonReturn { self.chooseServer() }
        }
    }
}

@main
struct ClientEntry {
    @MainActor
    static func main() {
        let app = NSApplication.shared
        let delegate = Client()
        app.delegate = delegate
        app.setActivationPolicy(.regular)
        withExtendedLifetime(delegate) { app.run() }
    }
}
