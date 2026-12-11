import AppKit
import Sparkle
import WebKit

@MainActor
final class Client: NSObject, NSApplicationDelegate, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    private var window: NSWindow!
    private var web: WKWebView!
    private var server: URL?
    private var updater: SPUStandardUpdaterController?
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

    func applicationDidFinishLaunching(_ notification: Notification) {
        if updatesEnabled && smokeURL == nil {
            updater = SPUStandardUpdaterController(startingUpdater: true, updaterDelegate: nil, userDriverDelegate: nil)
        }
        installMenu()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = smokeURL == nil ? .default() : .nonPersistent()
        if updatesEnabled {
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
        window.contentView = web
        window.center()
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
        if smokeURL != nil {
            print("Verified the Mac update menu against the isolated client fixture")
            exit(0)
        }
        updater?.checkForUpdates(nil)
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.name == "checkForOpenMausBotClientUpdates", message.frameInfo.isMainFrame,
              let origin = message.frameInfo.request.url, sameServer(origin) else { return }
        requestUpdateCheck()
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
