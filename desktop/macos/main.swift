import AppKit
import Foundation
import WebKit

final class AppDelegate: NSObject, NSApplicationDelegate, WKScriptMessageHandler, WKNavigationDelegate {
    private var window: NSWindow!
    private var webView: WKWebView!
    private var serverProcess: Process?
    private var serverPort: Int = 18787

    func applicationDidFinishLaunching(_ notification: Notification) {
        setupMainMenu()
        setupWindow()

        if let port = startBackendServer() {
            serverPort = port
            waitForHealthAndLoad(port: port, attemptsLeft: 25)
        } else {
            showStartupError("Node.js 런타임을 찾을 수 없거나 백엔드 포트를 열지 못했습니다.")
        }
    }

    func applicationWillTerminate(_ notification: Notification) {
        if let proc = serverProcess, proc.isRunning {
            proc.terminate()
            proc.waitUntilExit()
        }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        true
    }

    private func setupMainMenu() {
        let mainMenu = NSMenu()
        let appItem = NSMenuItem()
        mainMenu.addItem(appItem)
        let appMenu = NSMenu()
        appMenu.addItem(withTitle: "대구 교통 경보 종료", action: #selector(NSApplication.terminate(_:)), keyEquivalent: "q")
        appItem.submenu = appMenu
        NSApp.mainMenu = mainMenu
    }

    private func setupWindow() {
        let config = WKWebViewConfiguration()
        config.userContentController.add(self, name: "daeguNotify")

        webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = self
        webView.setValue(false, forKey: "drawsBackground")

        let rect = NSRect(x: 0, y: 0, width: 1220, height: 820)
        window = NSWindow(
            contentRect: rect,
            styleMask: [.titled, .closable, .miniaturizable, .resizable],
            backing: .buffered,
            defer: false
        )
        window.title = "DAEGU TRAFFIC ALERT // T-800 HUD (Mac mini)"
        window.backgroundColor = NSColor(calibratedRed: 0.043, green: 0.055, blue: 0.075, alpha: 1.0)
        window.center()
        window.contentView = webView
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    private func findNodeBinary() -> String? {
        let candidates = [
            "/opt/homebrew/bin/node",
            "/usr/local/bin/node",
            "/usr/bin/node",
        ]
        return candidates.first { FileManager.default.isExecutableFile(atPath: $0) }
    }

    private func isPortAvailable(_ port: Int) -> Bool {
        let sock = socket(AF_INET, SOCK_STREAM, 0)
        if sock < 0 { return false }
        defer { close(sock) }

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = in_port_t(UInt16(port).bigEndian)
        addr.sin_addr.s_addr = inet_addr("127.0.0.1")

        let res = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                Darwin.bind(sock, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        return res == 0
    }

    private func startBackendServer() -> Int? {
        guard let nodePath = findNodeBinary(),
              let resPath = Bundle.main.resourcePath else {
            return nil
        }

        let appBundleRoot = (resPath as NSString).appendingPathComponent("app")
        let serverScript = (appBundleRoot as NSString).appendingPathComponent("backend/src/server.mjs")
        guard FileManager.default.fileExists(atPath: serverScript) else {
            return nil
        }

        guard let chosenPort = (18787...18815).first(where: { isPortAvailable($0) }) else {
            return nil
        }

        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first!
            .appendingPathComponent("DaeguTrafficAlert", isDirectory: true)
        try? FileManager.default.createDirectory(at: appSupport, withIntermediateDirectories: true)

        var env = ProcessInfo.processInfo.environment
        env["PORT"] = String(chosenPort)
        env["DAEGU_DATA_DIR"] = appSupport.path
        env["DAEGU_ENV_FILE"] = appSupport.appendingPathComponent(".env").path

        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: nodePath)
        proc.arguments = [serverScript]
        proc.currentDirectoryURL = URL(fileURLWithPath: appBundleRoot)
        proc.environment = env

        let logPipe = Pipe()
        proc.standardOutput = logPipe
        proc.standardError = logPipe

        do {
            try proc.run()
            serverProcess = proc
            return chosenPort
        } catch {
            return nil
        }
    }

    private func waitForHealthAndLoad(port: Int, attemptsLeft: Int) {
        guard let healthUrl = URL(string: "http://127.0.0.1:\(port)/health") else { return }
        let task = URLSession.shared.dataTask(with: healthUrl) { [weak self] _, response, _ in
            guard let self = self else { return }
            if let http = response as? HTTPURLResponse, http.statusCode == 200 {
                DispatchQueue.main.async {
                    if let homeUrl = URL(string: "http://127.0.0.1:\(port)/") {
                        self.webView.load(URLRequest(url: homeUrl))
                    }
                }
            } else if attemptsLeft > 0 {
                DispatchQueue.global().asyncAfter(deadline: .now() + 0.2) {
                    self.waitForHealthAndLoad(port: port, attemptsLeft: attemptsLeft - 1)
                }
            } else {
                DispatchQueue.main.async {
                    self.showStartupError("백엔드 서버(/health)가 응답하지 않습니다.")
                }
            }
        }
        task.resume()
    }

    private func showStartupError(_ msg: String) {
        let html = """
        <html><body style="background:#0B0E13;color:#F2F5F8;font-family:-apple-system,sans-serif;padding:40px;">
        <h2 style="color:#E10600;">DAEGU TRAFFIC ALERT // STARTUP ERROR</h2>
        <p>\(msg)</p></body></html>
        """
        webView.loadHTMLString(html, baseURL: nil)
    }

    // JS → Native macOS 데스크톱 알림 & 등급별 사운드 브리지
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.name == "daeguNotify",
              let dict = message.body as? [String: Any] else { return }

        let title = (dict["title"] as? String) ?? "대구 교통 경보"
        let body = (dict["body"] as? String) ?? ""
        let grade = (dict["grade"] as? String) ?? "NORMAL"

        let soundName: String? = switch grade {
        case "DANGER": "Sosumi"
        case "WARNING": "Basso"
        case "CAUTION": "Tink"
        default: "Pop"
        }

        if let sName = soundName, let sound = NSSound(named: NSSound.Name(sName)) {
            sound.play()
        }

        let cleanTitle = title.replacingOccurrences(of: "\"", with: "'")
        let cleanBody = body.replacingOccurrences(of: "\"", with: "'")
        let script = "display notification \"\(cleanBody)\" with title \"\(cleanTitle)\""
        DispatchQueue.global(qos: .userInitiated).async {
            let p = Process()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
            p.arguments = ["-e", script]
            try? p.run()
        }
    }

    // 외부 카카오맵 웹 링크는 macOS 기본 브라우저에서 열기
    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if let url = navigationAction.request.url,
           let host = url.host,
           host != "127.0.0.1" && host != "localhost" {
            NSWorkspace.shared.open(url)
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }
}

let app = NSApplication.shared
let delegate = AppDelegate()
app.setActivationPolicy(.regular)
app.delegate = delegate
app.run()
