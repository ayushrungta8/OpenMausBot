import AppKit
import CryptoKit
import Darwin
import WebKit

private struct ClientUpdate {
    let version: String
    let installer: URL

    private struct Release: Decodable {
        struct Asset: Decodable {
            let name: String
            let state: String
            let browser_download_url: String
        }
        let tag_name: String
        let draft: Bool
        let prerelease: Bool
        let assets: [Asset]
    }

    static let endpoint = URL(string: "https://api.github.com/repos/ayushrungta8/OpenMausBot/releases/latest")!

    func download(from fixture: URL?) async throws -> URL {
        let folder = fixture ?? installer.deletingLastPathComponent()
        let name = installer.lastPathComponent
        let (checksums, checksumResponse) = try await URLSession.shared.data(
            for: URLRequest(url: folder.appendingPathComponent("SHA256SUMS-macos.txt"), timeoutInterval: 20)
        )
        guard (checksumResponse as? HTTPURLResponse)?.statusCode == 200,
              checksums.count < 4096,
              let line = String(data: checksums, encoding: .utf8)?.split(whereSeparator: \.isNewline).first
        else { throw URLError(.cannotDecodeContentData) }
        let fields = line.split(whereSeparator: \.isWhitespace)
        guard fields.count == 2, fields[0].count == 64, fields[1] == name else {
            throw URLError(.cannotDecodeContentData)
        }
        let (temporary, response) = try await URLSession.shared.download(
            for: URLRequest(url: folder.appendingPathComponent(name), timeoutInterval: 60)
        )
        defer { try? FileManager.default.removeItem(at: temporary) }
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let file = try FileHandle(forReadingFrom: temporary)
        defer { try? file.close() }
        var hash = SHA256()
        while let bytes = try file.read(upToCount: 256 * 1024), !bytes.isEmpty {
            hash.update(data: bytes)
        }
        let actual = hash.finalize().map { String(format: "%02x", $0) }.joined()
        guard actual == fields[0].lowercased() else { throw URLError(.cannotDecodeContentData) }

        let files = FileManager.default
        let cache = try files.url(for: .cachesDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        let staging = cache.appendingPathComponent("com.openmausbot.client.ayush/Updates/\(UUID().uuidString)", isDirectory: true)
        try files.createDirectory(at: staging, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
        let destination = staging.appendingPathComponent(name)
        try files.moveItem(at: temporary, to: destination)
        if fixture == nil {
            // URLSession downloads do not acquire the browser's quarantine metadata.
            let value = "0081;\(String(Int(Date().timeIntervalSince1970), radix: 16));OpenMausBot Client;\(UUID().uuidString)"
            let status = value.withCString { bytes in
                destination.path.withCString { path in
                    setxattr(path, "com.apple.quarantine", bytes, strlen(bytes), 0, 0)
                }
            }
            guard status == 0 else { throw POSIXError(.EIO) }
        }
        return destination
    }

    static func versionParts(_ version: String) -> [Int]? {
        let pattern = #"^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})-fork\.[1-9][0-9]?$"#
        guard version.range(of: pattern, options: .regularExpression) == version.startIndex..<version.endIndex
        else { return nil }
        return version.replacingOccurrences(of: "-fork.", with: ".").split(separator: ".").compactMap { Int($0) }
    }

    static func find(installed: [Int], endpoint: URL) async throws -> ClientUpdate? {
        var request = URLRequest(url: endpoint, timeoutInterval: 15)
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        let release = try JSONDecoder().decode(Release.self, from: data)
        guard !release.draft, !release.prerelease, release.tag_name.hasPrefix("ayush-v") else {
            throw URLError(.cannotParseResponse)
        }
        let version = String(release.tag_name.dropFirst("ayush-v".count))
        guard let parts = versionParts(version) else { throw URLError(.cannotParseResponse) }
        guard installed.lexicographicallyPrecedes(parts) else { return nil }
        let name = "OpenMausBot-Client-\(version)-arm64.dmg"
        let download = "https://github.com/ayushrungta8/OpenMausBot/releases/download/\(release.tag_name)/\(name)"
        guard release.assets.contains(where: {
            $0.name == name && $0.state == "uploaded" && $0.browser_download_url == download
        }), let installer = URL(string: download) else { throw URLError(.resourceUnavailable) }
        return ClientUpdate(version: version, installer: installer)
    }
}

@MainActor
final class Client: NSObject, NSApplicationDelegate, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    private var window: NSWindow!
    private var web: WKWebView!
    private var server: URL?
    private var updateCheckRunning = false
    private var manualUpdateCheck = false
    private var lastAutomaticCheck: Date?
    private var offeredUpdate: ClientUpdate?
    private let updateBanner = NSStackView()
    private let updateMessage = NSTextField(labelWithString: "")
    private let updateButton = NSButton()
    private let dismissUpdateButton = NSButton()
    private let updateProgress = NSProgressIndicator()
    private var installer: URL?
    private var downloadingUpdate = false
    private var fixtureRetriedDownload = false
    private var updateBannerWidth: NSLayoutConstraint?
    private var lastNotifiedRelease: String? {
        get { smokeURL == nil ? UserDefaults.standard.string(forKey: "lastNotifiedClientRelease") : fixtureNotice }
        set {
            if smokeURL == nil {
                UserDefaults.standard.set(newValue, forKey: "lastNotifiedClientRelease")
            } else {
                fixtureNotice = newValue
            }
        }
    }
    private var fixtureNotice: String?
    private let smokeURL: URL? = {
        let arguments = CommandLine.arguments
        guard arguments.count == 3, arguments[1] == "--fixture",
              let url = URL(string: arguments[2]), url.scheme == "http",
              url.host == "127.0.0.1", url.port != nil else { return nil }
        return url
    }()
    private var installedReleaseVersion: String? {
        smokeURL == nil ? Bundle.main.object(forInfoDictionaryKey: "OpenMausBotReleaseVersion") as? String
            : "0.1.198-fork.2"
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        installMenu()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = smokeURL == nil ? .default() : .nonPersistent()
        if installedReleaseVersion != nil {
            configuration.userContentController.add(self, name: "checkForOpenMausBotClientUpdates")
        }
        web = WKWebView(frame: .zero, configuration: configuration)
        web.navigationDelegate = self
        web.uiDelegate = self

        window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 1120, height: 760),
                          styleMask: [.titled, .closable, .miniaturizable, .resizable],
                          backing: .buffered, defer: false)
        window.title = "OpenMausBot Client"
        window.minSize = NSSize(width: 360, height: 460)
        updateButton.title = "Update"
        updateButton.target = self
        updateButton.action = #selector(downloadOfferedUpdate)
        dismissUpdateButton.title = "Dismiss"
        dismissUpdateButton.target = self
        dismissUpdateButton.action = #selector(dismissUpdateBanner)
        updateProgress.style = .spinning
        updateProgress.controlSize = .small
        updateProgress.isHidden = true
        updateBanner.spacing = 8
        updateBanner.edgeInsets = NSEdgeInsets(top: 5, left: 12, bottom: 5, right: 12)
        updateMessage.lineBreakMode = .byTruncatingTail
        updateMessage.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        updateBanner.addArrangedSubview(updateMessage)
        updateBanner.addArrangedSubview(NSView())
        updateBanner.addArrangedSubview(updateProgress)
        updateBanner.addArrangedSubview(updateButton)
        updateBanner.addArrangedSubview(dismissUpdateButton)
        updateBanner.isHidden = true
        let content = NSStackView(views: [updateBanner, web])
        content.orientation = .vertical
        content.alignment = .leading
        content.spacing = 0
        window.contentView = content
        web.widthAnchor.constraint(equalTo: content.widthAnchor).isActive = true
        updateBannerWidth = updateBanner.widthAnchor.constraint(equalTo: content.widthAnchor)
        window.center()
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)

        if let url = smokeURL ?? Self.address(UserDefaults.standard.string(forKey: "serverURL")) {
            connect(url)
        } else {
            chooseServer()
        }
        if NSApp.isActive { applicationDidBecomeActive(notification) }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }

    func applicationDidBecomeActive(_ notification: Notification) {
        guard window != nil, smokeURL == nil, !updateCheckRunning,
              lastAutomaticCheck.map({ Date().timeIntervalSince($0) >= 3_600 }) ?? true else { return }
        lastAutomaticCheck = Date()
        checkForUpdates(manual: false)
    }

    private func installMenu() {
        let root = NSMenu()
        let appItem = NSMenuItem()
        let appMenu = NSMenu()
        if installedReleaseVersion != nil {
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
            ("Cut", "cut:", "x"), ("Copy", "copy:", "c"),
            ("Paste", "paste:", "v"), ("Select All", "selectAll:", "a")
        ] {
            edit.submenu?.addItem(withTitle: title, action: Selector(action), keyEquivalent: key)
        }
        root.addItem(edit)

        let connectionItem = NSMenuItem()
        let connection = NSMenu(title: "Server")
        connectionItem.submenu = connection
        let change = connection.addItem(withTitle: "Change Server…", action: #selector(chooseServer), keyEquivalent: ",")
        let reload = connection.addItem(withTitle: "Reconnect", action: #selector(reconnect), keyEquivalent: "r")
        change.target = self
        reload.target = self
        root.addItem(connectionItem)
        NSApp.mainMenu = root
    }

    @objc private func requestUpdateCheck() {
        checkForUpdates(manual: true)
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.name == "checkForOpenMausBotClientUpdates", message.frameInfo.isMainFrame,
              let origin = message.frameInfo.request.url, sameServer(origin) else { return }
        requestUpdateCheck()
    }

    private func checkForUpdates(manual: Bool) {
        guard !downloadingUpdate, let installedReleaseVersion,
              let installed = ClientUpdate.versionParts(installedReleaseVersion) else { return }
        manualUpdateCheck = manualUpdateCheck || manual
        guard !updateCheckRunning else { return }
        updateCheckRunning = true
        Task {
            let result: Result<ClientUpdate?, Error>
            do {
                let endpoint = smokeURL?.appendingPathComponent("release") ?? ClientUpdate.endpoint
                result = .success(try await ClientUpdate.find(installed: installed, endpoint: endpoint))
            } catch {
                result = .failure(error)
            }
            let showResult = manualUpdateCheck
            manualUpdateCheck = false
            updateCheckRunning = false
            showUpdateResult(result, manual: showResult)
            if smokeURL != nil {
                verifyUpdateFixture(result, manual: showResult)
            }
        }
    }

    private func showUpdateResult(_ result: Result<ClientUpdate?, Error>, manual: Bool) {
        if case let .success(update?) = result {
            if manual || lastNotifiedRelease != update.version {
                lastNotifiedRelease = update.version
                if offeredUpdate?.version != update.version { installer = nil }
                offeredUpdate = update
                updateButton.title = installer == nil ? "Update" : "Open Installer"
                updateMessage.stringValue = "OpenMausBot \(update.version) is available"
                updateBanner.isHidden = false
                updateBannerWidth?.isActive = true
            }
            return
        }
        guard manual, smokeURL == nil else { return }
        let alert = NSAlert()
        switch result {
        case .success:
            alert.messageText = "OpenMausBot is up to date"
        case .failure:
            alert.messageText = "Couldn’t check for updates"
            alert.informativeText = "Try again later."
        }
        alert.beginSheetModal(for: window, completionHandler: nil)
    }

    @objc private func downloadOfferedUpdate() {
        guard let offeredUpdate, !downloadingUpdate else { return }
        if let installer {
            openInstaller(installer)
            return
        }
        downloadingUpdate = true
        updateButton.isEnabled = false
        dismissUpdateButton.isEnabled = false
        updateMessage.stringValue = "Downloading OpenMausBot \(offeredUpdate.version)…"
        updateProgress.isHidden = false
        updateProgress.startAnimation(nil)
        Task {
            let download = try? await offeredUpdate.download(from: smokeURL)
            downloadingUpdate = false
            updateProgress.stopAnimation(nil)
            updateProgress.isHidden = true
            updateButton.isEnabled = true
            dismissUpdateButton.isEnabled = true
            guard let download else {
                updateMessage.stringValue = "Couldn’t download the update."
                updateButton.title = "Retry"
                if smokeURL != nil {
                    guard !fixtureRetriedDownload else { exit(1) }
                    fixtureRetriedDownload = true
                    updateButton.performClick(nil)
                }
                return
            }
            installer = download
            updateButton.title = "Open Installer"
            if smokeURL != nil {
                try? FileManager.default.removeItem(at: download.deletingLastPathComponent())
                guard fixtureRetriedDownload else { exit(1) }
                print("Retried the failed download and verified the Mac installer from the isolated fixture")
                exit(0)
            }
            openInstaller(download)
        }
    }

    private func openInstaller(_ installer: URL) {
        if NSWorkspace.shared.open(installer) {
            updateMessage.stringValue = "Replace OpenMausBot Client using the opened installer."
        } else {
            NSWorkspace.shared.activateFileViewerSelecting([installer])
            updateMessage.stringValue = "Open the downloaded installer in Finder."
        }
    }

    @objc private func dismissUpdateBanner() {
        offeredUpdate = nil
        installer = nil
        updateBannerWidth?.isActive = false
        updateBanner.isHidden = true
    }

    private func verifyUpdateFixture(_ result: Result<ClientUpdate?, Error>, manual: Bool) {
        guard manual, case let .success(update?) = result, update.version == "0.1.198-fork.10",
              update.installer.lastPathComponent == "OpenMausBot-Client-0.1.198-fork.10-arm64.dmg",
              !updateBanner.isHidden else {
            FileHandle.standardError.write(Data("Client failed the update check fixture\n".utf8))
            exit(1)
        }
        dismissUpdateBanner()
        showUpdateResult(result, manual: false)
        guard updateBanner.isHidden else {
            FileHandle.standardError.write(Data("Client repeated the same update notice\n".utf8))
            exit(1)
        }
        showUpdateResult(result, manual: true)
        updateButton.performClick(nil)
        guard downloadingUpdate && !updateProgress.isHidden else { exit(1) }
    }

    private static func address(_ value: String?) -> URL? {
        guard let value, var parts = URLComponents(string: value.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "https", let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil,
              parts.path.isEmpty || parts.path == "/" else { return nil }
        parts.path = "/"
        return parts.url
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
            if action.navigationType == .linkActivated, ["https", "http"].contains(url.scheme) {
                NSWorkspace.shared.open(url)
            }
        }
    }

    func webView(_ view: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if let url = action.request.url {
            if sameServer(url) { web.load(action.request) }
            else if action.navigationType == .linkActivated, ["https", "http"].contains(url.scheme) {
                NSWorkspace.shared.open(url)
            }
        }
        return nil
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
