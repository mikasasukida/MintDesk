#define _WIN32_WINNT 0x0601
#include <winsock2.h>
#include <windows.h>
#include <iphlpapi.h>
#include <shellapi.h>
#include <shlobj.h>
#include <urlmon.h>
#include <wincrypt.h>
#include <ws2tcpip.h>

#include <filesystem>
#include <fstream>
#include <algorithm>
#include <cctype>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#pragma comment(lib, "iphlpapi.lib")

namespace {
constexpr int kStartButton = 1001;
constexpr int kStopButton = 1002;
constexpr int kFilesButton = 1003;
constexpr int kConfigButton = 1004;
constexpr int kRefreshButton = 1005;
constexpr int kUpdateButton = 1006;
constexpr int kApplyVideoButton = 1007;
constexpr int kToggleFilePanelButton = 1008;
constexpr int kDownloadButtonBase = 7000;
constexpr UINT_PTR kTimerId = 1;
constexpr UINT kStatusMessage = WM_APP + 1;
constexpr UINT kUpdateFinishedMessage = WM_APP + 2;
constexpr UINT kTrayMessage = WM_APP + 3;
constexpr UINT kExitMessage = WM_APP + 4;
constexpr UINT kTrayOpenCommand = 1101;
constexpr UINT kTrayExitCommand = 1102;
constexpr UINT kTrayIconId = 1;
constexpr wchar_t kCurrentVersion[] = L"0.3.2";
constexpr wchar_t kManifestUrl[] = L"https://api.github.com/repos/mikasasukida/MintDesk/contents/release/latest.json?ref=main";

HWND g_status = nullptr;
HWND g_ip = nullptr;
HWND g_start = nullptr;
HWND g_stop = nullptr;
HWND g_resolutionCombo = nullptr;
HWND g_fpsCombo = nullptr;
HWND g_filePanelToggle = nullptr;
HWND g_dropZone = nullptr;
HANDLE g_hostProcess = nullptr;
HFONT g_titleFont = nullptr;
HFONT g_bodyFont = nullptr;
HBRUSH g_panelBrush = nullptr;
bool g_updateRunning = false;
bool g_dropZoneMinimized = false;
bool g_trayIconAdded = false;
bool g_trayIconOwned = false;
NOTIFYICONDATAW g_trayIcon{};
int g_offerScroll = 0;
const std::vector<std::pair<std::wstring, std::wstring>> kResolutionOptions{
    {L"原生分辨率", L"native"},
    {L"2560 x 1600 像素", L"2560x1600"},
    {L"2560 x 1440 像素", L"2560x1440"},
    {L"1920 x 1200 像素", L"1920x1200"},
    {L"1920 x 1080 像素", L"1920x1080"},
    {L"1600 x 900 像素", L"1600x900"},
    {L"1280 x 720 像素", L"1280x720"},
};
const std::vector<std::wstring> kFrameRateOptions{
    L"15 帧/秒", L"24 帧/秒", L"30 帧/秒", L"45 帧/秒", L"60 帧/秒", L"90 帧/秒", L"120 帧/秒"
};

struct IncomingOffer {
    std::wstring id;
    std::string rawName;
    std::wstring name;
    uint64_t size = 0;
};

std::vector<IncomingOffer> g_incomingOffers;
std::vector<HWND> g_downloadButtons;

std::filesystem::path AppDirectory() {
    wchar_t buffer[MAX_PATH]{};
    const DWORD length = GetModuleFileNameW(nullptr, buffer, MAX_PATH);
    return std::filesystem::path(std::wstring(buffer, length)).parent_path();
}

std::filesystem::path HostExecutable() {
    return AppDirectory() / L"MintDeskHost.exe";
}

std::filesystem::path ReceivedDirectory() {
    return L"D:\\MintDesk\\Received";
}

std::filesystem::path PendingDirectory() {
    return L"D:\\MintDesk\\Pending";
}

std::wstring Utf8ToWide(const std::string& value) {
    if (value.empty()) {
        return {};
    }
    const int length = MultiByteToWideChar(CP_UTF8, 0, value.data(), static_cast<int>(value.size()), nullptr, 0);
    if (length <= 0) {
        return std::wstring(value.begin(), value.end());
    }
    std::wstring result(static_cast<size_t>(length), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, value.data(), static_cast<int>(value.size()), result.data(), length);
    return result;
}

std::string WideToUtf8(const std::wstring& value) {
    if (value.empty()) {
        return {};
    }
    const int length = WideCharToMultiByte(CP_UTF8, 0, value.data(), static_cast<int>(value.size()), nullptr, 0, nullptr, nullptr);
    if (length <= 0) {
        return std::string(value.begin(), value.end());
    }
    std::string result(static_cast<size_t>(length), '\0');
    WideCharToMultiByte(CP_UTF8, 0, value.data(), static_cast<int>(value.size()), result.data(), length, nullptr, nullptr);
    return result;
}

std::wstring CurrentIPv4() {
    ULONG size = 0;
    GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST, nullptr, nullptr, &size);
    if (size == 0) {
        return L"Unavailable";
    }

    std::vector<BYTE> buffer(size);
    auto* adapters = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(buffer.data());
    if (GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST, nullptr, adapters, &size) != NO_ERROR) {
        return L"Unavailable";
    }

    for (auto* adapter = adapters; adapter; adapter = adapter->Next) {
        if (adapter->OperStatus != IfOperStatusUp || adapter->IfType == IF_TYPE_SOFTWARE_LOOPBACK) {
            continue;
        }
        for (auto* address = adapter->FirstUnicastAddress; address; address = address->Next) {
            if (!address->Address.lpSockaddr || address->Address.lpSockaddr->sa_family != AF_INET) {
                continue;
            }
            auto* ipv4 = reinterpret_cast<sockaddr_in*>(address->Address.lpSockaddr);
            const DWORD hostOrder = ntohl(ipv4->sin_addr.S_un.S_addr);
            if ((hostOrder >> 24) == 127 || (hostOrder >> 24) == 169 ||
                (hostOrder >> 24) == 198) {
                continue;
            }
            wchar_t result[INET_ADDRSTRLEN]{};
            InetNtopW(AF_INET, &ipv4->sin_addr, result, INET_ADDRSTRLEN);
            return result;
        }
    }
    return L"Unavailable";
}

bool IsHostRunning() {
    return g_hostProcess && WaitForSingleObject(g_hostProcess, 0) == WAIT_TIMEOUT;
}

void SetStatus(const std::wstring& status) {
    if (g_status) {
        SetWindowTextW(g_status, status.c_str());
    }
}

void PostStatus(HWND window, const std::wstring& status) {
    auto* message = new std::wstring(status);
    if (!PostMessageW(window, kStatusMessage, 0, reinterpret_cast<LPARAM>(message))) {
        delete message;
    }
}

std::wstring ExtractJsonString(const std::string& json, const std::string& key) {
    const std::string marker = "\"" + key + "\"";
    const size_t keyPosition = json.find(marker);
    if (keyPosition == std::string::npos) {
        return {};
    }
    const size_t colon = json.find(':', keyPosition + marker.size());
    const size_t firstQuote = json.find('"', colon + 1);
    const size_t secondQuote = json.find('"', firstQuote + 1);
    if (colon == std::string::npos || firstQuote == std::string::npos || secondQuote == std::string::npos) {
        return {};
    }
    const std::string value = json.substr(firstQuote + 1, secondQuote - firstQuote - 1);
    return std::wstring(value.begin(), value.end());
}

std::string ExtractJsonAscii(const std::string& json, const std::string& key) {
    const std::wstring value = ExtractJsonString(json, key);
    return std::string(value.begin(), value.end());
}

std::string DecodeGithubContent(const std::string& json) {
    std::string encoded = ExtractJsonAscii(json, "content");
    std::string normalized;
    normalized.reserve(encoded.size());
    for (size_t index = 0; index < encoded.size(); ++index) {
        if (encoded[index] == '\\' && index + 1 < encoded.size() && encoded[index + 1] == 'n') {
            ++index;
        } else if (!std::isspace(static_cast<unsigned char>(encoded[index]))) {
            normalized.push_back(encoded[index]);
        }
    }

    DWORD decodedSize = 0;
    if (normalized.empty() || !CryptStringToBinaryA(normalized.c_str(), 0, CRYPT_STRING_BASE64_ANY,
                                                     nullptr, &decodedSize, nullptr, nullptr)) {
        return {};
    }
    std::string decoded(decodedSize, '\0');
    if (!CryptStringToBinaryA(normalized.c_str(), 0, CRYPT_STRING_BASE64_ANY,
                              reinterpret_cast<BYTE*>(decoded.data()), &decodedSize, nullptr, nullptr)) {
        return {};
    }
    decoded.resize(decodedSize);
    return decoded;
}

std::filesystem::path TemporaryFile(const wchar_t* name) {
    wchar_t buffer[MAX_PATH]{};
    const DWORD length = GetTempPathW(MAX_PATH, buffer);
    return std::filesystem::path(std::wstring(buffer, length)) / name;
}

void CheckForUpdates(HWND window) {
    if (g_updateRunning) {
        return;
    }
    g_updateRunning = true;
    EnableWindow(GetDlgItem(window, kUpdateButton), FALSE);
    SetStatus(L"Checking for updates...");

    std::thread([window]() {
        const auto manifestPath = TemporaryFile(L"mintdesk-latest.json");
        const HRESULT downloadResult = URLDownloadToFileW(
            nullptr,
            kManifestUrl,
            manifestPath.c_str(),
            0,
            nullptr
        );

        std::wstring result;
        if (FAILED(downloadResult)) {
            result = L"Update check failed. Check your internet connection.";
        } else {
            std::ifstream input(manifestPath, std::ios::binary);
            std::string json((std::istreambuf_iterator<char>(input)), std::istreambuf_iterator<char>());
            std::wstring version = ExtractJsonString(json, "version");
            if (version.empty()) {
                const std::string decodedManifest = DecodeGithubContent(json);
                version = ExtractJsonString(decodedManifest, "version");
                if (!version.empty()) {
                    json = decodedManifest;
                }
            }
            if (version.empty()) {
                result = L"Update manifest is invalid.";
            } else if (version == kCurrentVersion) {
                result = L"MintDesk is up to date (v" + std::wstring(kCurrentVersion) + L").";
            } else {
                const std::wstring packageUrl = ExtractJsonString(json, "downloadUrl");
                if (packageUrl.empty()) {
                    result = L"A new version was found, but its download link is missing.";
                } else {
                    const int choice = MessageBoxW(
                        window,
                        (L"New version v" + version + L" is available. Download and install it now?").c_str(),
                        L"MintDesk Update",
                        MB_YESNO | MB_ICONINFORMATION
                    );
                    if (choice == IDYES) {
                        const auto zipPath = TemporaryFile(L"MintDesk-update.zip");
                        PostStatus(window, L"Downloading update...");
                        if (SUCCEEDED(URLDownloadToFileW(nullptr, packageUrl.c_str(), zipPath.c_str(), 0, nullptr))) {
                            const auto scriptPath = TemporaryFile(L"MintDesk-update.ps1");
                            std::wofstream script(scriptPath);
                            const auto appDirectory = AppDirectory().wstring();
                            script << L"$app='" << appDirectory << L"'\n";
                            script << L"$zip='" << zipPath.wstring() << L"'\n";
                            script << L"$stage=Join-Path $env:TEMP 'MintDesk-update-stage'\n";
                            script << L"while (Get-Process -Id " << GetCurrentProcessId() << L" -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 300 }\n";
                            script << L"Remove-Item -LiteralPath $stage -Recurse -Force -ErrorAction SilentlyContinue\n";
                            script << L"Expand-Archive -LiteralPath $zip -DestinationPath $stage -Force\n";
                            script << L"Get-ChildItem -LiteralPath $stage | Where-Object { $_.Name -ne 'MintDeskHost.ini' } | Copy-Item -Destination $app -Recurse -Force\n";
                            script << L"Start-Process (Join-Path $app 'MintDeskHostApp.exe')\n";
                            script.close();

                            ShellExecuteW(
                                nullptr,
                                L"open",
                                L"powershell.exe",
                                (L"-NoProfile -ExecutionPolicy Bypass -File \"" + scriptPath.wstring() + L"\"").c_str(),
                                nullptr,
                                SW_HIDE
                            );
                            PostMessageW(window, kExitMessage, 0, 0);
                            return;
                        }
                        result = L"Update download failed.";
                    } else {
                        result = L"Update postponed.";
                    }
                }
            }
        }

        auto* message = new std::wstring(result);
        PostMessageW(window, kUpdateFinishedMessage, 0, reinterpret_cast<LPARAM>(message));
    }).detach();
}

void RefreshIncomingOffers(bool forceControls = false) {
    std::vector<IncomingOffer> offers;
    std::error_code error;
    const auto directory = PendingDirectory();
    if (std::filesystem::exists(directory, error)) {
        for (const auto& entry : std::filesystem::directory_iterator(directory, error)) {
            if (error || !entry.is_regular_file(error) || entry.path().extension() != L".txt") {
                continue;
            }
            std::ifstream file(entry.path(), std::ios::binary);
            std::string rawName;
            std::string rawSize;
            std::getline(file, rawName);
            std::getline(file, rawSize);
            if (rawName.empty()) {
                continue;
            }
            IncomingOffer offer;
            offer.id = entry.path().stem().wstring();
            offer.rawName = rawName;
            offer.name = Utf8ToWide(rawName);
            try {
                offer.size = std::stoull(rawSize);
            } catch (...) {
                offer.size = 0;
            }
            offers.push_back(std::move(offer));
        }
    }
    const bool changed = offers.size() != g_incomingOffers.size() ||
        !std::equal(offers.begin(), offers.end(), g_incomingOffers.begin(),
            [](const IncomingOffer& left, const IncomingOffer& right) {
                return left.id == right.id && left.rawName == right.rawName && left.size == right.size;
            });
    g_incomingOffers = std::move(offers);
    g_offerScroll = std::clamp(g_offerScroll, 0, std::max(0, static_cast<int>(g_incomingOffers.size()) - 3));
    if (g_dropZone) {
        if (changed || forceControls) {
            for (HWND button : g_downloadButtons) {
                DestroyWindow(button);
            }
            g_downloadButtons.clear();
        }
        if ((changed || forceControls) && !g_dropZoneMinimized) {
            for (int visible = 0; visible < 3; ++visible) {
                const int index = g_offerScroll + visible;
                if (index >= static_cast<int>(g_incomingOffers.size())) {
                    break;
                }
                HWND button = CreateWindowW(
                    L"BUTTON",
                    L"下载",
                    WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_PUSHBUTTON,
                    414,
                    83 + visible * 52,
                    100,
                    34,
                    g_dropZone,
                    reinterpret_cast<HMENU>(kDownloadButtonBase + visible),
                    GetModuleHandleW(nullptr),
                    nullptr
                );
                SendMessageW(button, WM_SETFONT, reinterpret_cast<WPARAM>(g_bodyFont), TRUE);
                g_downloadButtons.push_back(button);
            }
        }
        InvalidateRect(g_dropZone, nullptr, TRUE);
    }
}

void AcceptIncomingOffer(size_t index) {
    if (index >= g_incomingOffers.size()) {
        return;
    }
    std::error_code error;
    const auto directory = PendingDirectory();
    std::filesystem::create_directories(directory, error);
    const auto& offer = g_incomingOffers[index];
    std::ofstream command(directory / (L"accept_" + offer.id + L".cmd"), std::ios::binary);
    if (command) {
        command << offer.rawName << "\n";
        SetStatus(L"Download requested: " + offer.name);
    }
}

std::wstring FormatBytes(uint64_t size) {
    if (size < 1024) return std::to_wstring(size) + L" B";
    if (size < 1024 * 1024) return std::to_wstring(size / 1024) + L" KB";
    if (size < 1024 * 1024 * 1024) return std::to_wstring(size / (1024 * 1024)) + L" MB";
    return std::to_wstring(size / (1024 * 1024 * 1024)) + L" GB";
}

void RefreshUi() {
    if (g_ip) {
        SetWindowTextW(g_ip, (L"IPv4  " + CurrentIPv4() + L"    |    视频 9000    控制 9001    文件 9002").c_str());
    }

    const bool running = IsHostRunning();
    EnableWindow(g_start, running ? FALSE : TRUE);
    EnableWindow(g_stop, running ? TRUE : FALSE);
    SetStatus(running ? L"主机运行中，可以连接" : L"主机未启动");
    RefreshIncomingOffers();
}

void StartHost() {
    if (IsHostRunning()) {
        return;
    }

    const auto executable = HostExecutable();
    if (!std::filesystem::exists(executable)) {
        MessageBoxW(nullptr, L"MintDeskHost.exe was not found beside this application.", L"MintDesk", MB_ICONERROR);
        return;
    }

    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    startup.dwFlags = STARTF_USESHOWWINDOW;
    startup.wShowWindow = SW_HIDE;
    PROCESS_INFORMATION process{};
    if (!CreateProcessW(
        executable.c_str(),
        nullptr,
        nullptr,
        nullptr,
        FALSE,
        CREATE_NO_WINDOW,
        nullptr,
        AppDirectory().c_str(),
        &startup,
        &process
    )) {
        MessageBoxW(nullptr, L"MintDeskHost could not be started.", L"MintDesk", MB_ICONERROR);
        return;
    }

    CloseHandle(process.hThread);
    g_hostProcess = process.hProcess;
    SetStatus(L"Starting capture and network services...");
    RefreshUi();
}

void StopHost() {
    if (!IsHostRunning()) {
        return;
    }
    TerminateProcess(g_hostProcess, 0);
    WaitForSingleObject(g_hostProcess, 2000);
    CloseHandle(g_hostProcess);
    g_hostProcess = nullptr;
    RefreshUi();
}

bool AddTrayIcon(HWND window) {
    if (g_trayIconAdded) {
        return true;
    }

    g_trayIcon = {};
    g_trayIcon.cbSize = sizeof(g_trayIcon);
    g_trayIcon.hWnd = window;
    g_trayIcon.uID = kTrayIconId;
    g_trayIcon.uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP;
    g_trayIcon.uCallbackMessage = kTrayMessage;
    const auto iconPath = AppDirectory() / L"mintdesk.ico";
    g_trayIcon.hIcon = static_cast<HICON>(LoadImageW(
        nullptr, iconPath.c_str(), IMAGE_ICON, GetSystemMetrics(SM_CXSMICON),
        GetSystemMetrics(SM_CYSMICON), LR_LOADFROMFILE | LR_DEFAULTSIZE));
    g_trayIconOwned = g_trayIcon.hIcon != nullptr;
    if (!g_trayIcon.hIcon) {
        g_trayIcon.hIcon = LoadIconW(nullptr, MAKEINTRESOURCEW(32512));
    }
    lstrcpynW(g_trayIcon.szTip, L"MintDesk Host 正在后台运行", ARRAYSIZE(g_trayIcon.szTip));

    g_trayIconAdded = Shell_NotifyIconW(NIM_ADD, &g_trayIcon) != FALSE;
    if (!g_trayIconAdded && g_trayIconOwned) {
        DestroyIcon(g_trayIcon.hIcon);
        g_trayIcon.hIcon = nullptr;
        g_trayIconOwned = false;
    }
    return g_trayIconAdded;
}

void RemoveTrayIcon() {
    if (g_trayIconAdded) {
        Shell_NotifyIconW(NIM_DELETE, &g_trayIcon);
        g_trayIconAdded = false;
    }
    if (g_trayIconOwned && g_trayIcon.hIcon) {
        DestroyIcon(g_trayIcon.hIcon);
        g_trayIcon.hIcon = nullptr;
        g_trayIconOwned = false;
    }
}

void HideToTray(HWND window) {
    if (!AddTrayIcon(window)) {
        SetStatus(L"无法创建托盘图标，主窗口保持打开。");
        return;
    }
    ShowWindow(window, SW_HIDE);
}

void RestoreFromTray(HWND window) {
    ShowWindow(window, SW_SHOW);
    ShowWindow(window, SW_RESTORE);
    SetForegroundWindow(window);
    RefreshUi();
}

void ShowTrayMenu(HWND window) {
    HMENU menu = CreatePopupMenu();
    if (!menu) {
        return;
    }
    AppendMenuW(menu, MF_STRING, kTrayOpenCommand, L"打开 MintDesk Host");
    AppendMenuW(menu, MF_SEPARATOR, 0, nullptr);
    AppendMenuW(menu, MF_STRING, kTrayExitCommand, L"退出并停止主机");
    POINT cursor{};
    GetCursorPos(&cursor);
    SetForegroundWindow(window);
    TrackPopupMenu(menu, TPM_RIGHTBUTTON, cursor.x, cursor.y, 0, window, nullptr);
    PostMessageW(window, WM_NULL, 0, 0);
    DestroyMenu(menu);
}

void ExitApplication(HWND window) {
    RemoveTrayIcon();
    StopHost();
    if (g_dropZone) {
        DestroyWindow(g_dropZone);
        g_dropZone = nullptr;
    }
    DestroyWindow(window);
}

void LoadVideoSettingsIntoControls() {
    const auto config = AppDirectory() / L"MintDeskHost.ini";
    wchar_t resolution[64] = L"native";
    wchar_t fps[16] = L"60";
    GetPrivateProfileStringW(L"MintDesk", L"resolution", L"native", resolution, 64, config.c_str());
    GetPrivateProfileStringW(L"MintDesk", L"fps", L"60", fps, 16, config.c_str());

    for (size_t index = 0; index < kResolutionOptions.size(); ++index) {
        if (kResolutionOptions[index].second == resolution) {
            SendMessageW(g_resolutionCombo, CB_SETCURSEL, index, 0);
            break;
        }
    }
    const std::wstring fpsValue = std::wstring(fps) + L" 帧/秒";
    for (size_t index = 0; index < kFrameRateOptions.size(); ++index) {
        if (kFrameRateOptions[index] == fpsValue) {
            SendMessageW(g_fpsCombo, CB_SETCURSEL, index, 0);
            break;
        }
    }
}

void ApplyVideoSettings() {
    const LRESULT resolutionIndex = SendMessageW(g_resolutionCombo, CB_GETCURSEL, 0, 0);
    const LRESULT fpsIndex = SendMessageW(g_fpsCombo, CB_GETCURSEL, 0, 0);
    if (resolutionIndex < 0 || fpsIndex < 0) {
        SetStatus(L"请先选择分辨率和帧率。");
        return;
    }

    const auto config = AppDirectory() / L"MintDeskHost.ini";
    const auto& resolution = kResolutionOptions[static_cast<size_t>(resolutionIndex)].second;
    const auto fps = std::to_wstring((fpsIndex == 0) ? 15 :
        fpsIndex == 1 ? 24 : fpsIndex == 2 ? 30 : fpsIndex == 3 ? 45 :
        fpsIndex == 4 ? 60 : fpsIndex == 5 ? 90 : 120);
    if (!WritePrivateProfileStringW(L"MintDesk", L"resolution", resolution.c_str(), config.c_str()) ||
        !WritePrivateProfileStringW(L"MintDesk", L"fps", fps.c_str(), config.c_str())) {
        SetStatus(L"画面设置保存失败。");
        return;
    }

    const bool restart = IsHostRunning();
    if (restart) {
        StopHost();
        StartHost();
        SetStatus(L"画面设置已应用，请在平板重新连接。");
    } else {
        SetStatus(L"画面设置已保存，启动主机后生效。");
    }
}

void ToggleFilePanel() {
    if (!g_dropZone || !g_filePanelToggle) {
        return;
    }
    if (IsWindowVisible(g_dropZone)) {
        ShowWindow(g_dropZone, SW_HIDE);
        SetWindowTextW(g_filePanelToggle, L"显示文件栏");
        return;
    }

    g_dropZoneMinimized = false;
    SetWindowPos(g_dropZone, HWND_TOPMOST, 0, 0, 540, 240,
                 SWP_NOMOVE | SWP_SHOWWINDOW | SWP_NOACTIVATE);
    RefreshIncomingOffers(true);
    InvalidateRect(g_dropZone, nullptr, TRUE);
    SetWindowTextW(g_filePanelToggle, L"隐藏文件栏");
}

void OpenPath(const std::filesystem::path& path) {
    std::filesystem::create_directories(path);
    ShellExecuteW(nullptr, L"open", path.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
}

bool PutFilesOnClipboard(const std::vector<std::wstring>& files) {
    if (files.empty() || !OpenClipboard(nullptr)) {
        return false;
    }

    EmptyClipboard();
    size_t characters = sizeof(DROPFILES) / sizeof(wchar_t) + 1;
    for (const auto& file : files) {
        characters += file.size() + 1;
    }

    HGLOBAL memory = GlobalAlloc(GHND, characters * sizeof(wchar_t));
    if (!memory) {
        CloseClipboard();
        return false;
    }

    auto* dropFiles = static_cast<DROPFILES*>(GlobalLock(memory));
    if (!dropFiles) {
        GlobalFree(memory);
        CloseClipboard();
        return false;
    }

    dropFiles->pFiles = sizeof(DROPFILES);
    dropFiles->fWide = TRUE;
    auto* target = reinterpret_cast<wchar_t*>(reinterpret_cast<BYTE*>(dropFiles) + sizeof(DROPFILES));
    for (const auto& file : files) {
        std::copy(file.begin(), file.end(), target);
        target += file.size() + 1;
    }
    *target = L'\0';
    GlobalUnlock(memory);

    if (!SetClipboardData(CF_HDROP, memory)) {
        GlobalFree(memory);
        CloseClipboard();
        return false;
    }
    CloseClipboard();
    return true;
}

void QueueDroppedFiles(HDROP drop) {
    const UINT count = DragQueryFileW(drop, 0xFFFFFFFF, nullptr, 0);
    std::vector<std::wstring> files;
    for (UINT index = 0; index < count; ++index) {
        const UINT length = DragQueryFileW(drop, index, nullptr, 0);
        std::wstring path(length + 1, L'\0');
        DragQueryFileW(drop, index, path.data(), length + 1);
        path.resize(length);
        files.push_back(std::move(path));
    }
    DragFinish(drop);
    if (PutFilesOnClipboard(files)) {
        SetStatus(files.size() == 1 ? L"File queued for Android transfer" : L"Files queued for Android transfer");
    } else {
        SetStatus(L"Could not queue dropped file");
    }
}

LRESULT CALLBACK DropZoneProc(HWND window, UINT message, WPARAM wParam, LPARAM lParam) {
    static POINT dragOffset{};
    switch (message) {
    case WM_CREATE:
        DragAcceptFiles(window, TRUE);
        return 0;
    case WM_LBUTTONDOWN: {
        const int x = static_cast<short>(LOWORD(lParam));
        const int y = static_cast<short>(HIWORD(lParam));
        RECT bounds{};
        GetClientRect(window, &bounds);
        if (y < 34) {
            if (x > bounds.right - 34) {
                g_dropZoneMinimized = !g_dropZoneMinimized;
                SetWindowPos(window, nullptr, 0, 0, 540, g_dropZoneMinimized ? 34 : 240,
                             SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
                RefreshIncomingOffers(true);
                InvalidateRect(window, nullptr, TRUE);
            } else {
                dragOffset.x = x;
                dragOffset.y = y;
                SetCapture(window);
            }
        } else if (!g_dropZoneMinimized && x >= 282) {
            SetFocus(window);
        }
        return 0;
    }
    case WM_MOUSEMOVE:
        if (GetCapture() == window && (wParam & MK_LBUTTON)) {
            POINT cursor{};
            GetCursorPos(&cursor);
            SetWindowPos(window, nullptr, cursor.x - dragOffset.x, cursor.y - dragOffset.y, 0, 0,
                         SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
        }
        return 0;
    case WM_MOUSEWHEEL: {
        if (g_dropZoneMinimized) {
            return 0;
        }
        POINT cursor{};
        GetCursorPos(&cursor);
        ScreenToClient(window, &cursor);
        if (cursor.x >= 282 && cursor.y >= 44) {
            const int maximum = std::max(0, static_cast<int>(g_incomingOffers.size()) - 3);
            const int direction = GET_WHEEL_DELTA_WPARAM(wParam) > 0 ? -1 : 1;
            g_offerScroll = std::clamp(g_offerScroll + direction, 0, maximum);
            RefreshIncomingOffers(true);
        }
        return 0;
    }
    case WM_LBUTTONUP:
        if (GetCapture() == window) {
            ReleaseCapture();
        }
        return 0;
    case WM_DROPFILES:
        QueueDroppedFiles(reinterpret_cast<HDROP>(wParam));
        InvalidateRect(window, nullptr, TRUE);
        return 0;
    case WM_PAINT: {
        PAINTSTRUCT paint{};
        HDC dc = BeginPaint(window, &paint);
        RECT bounds{};
        GetClientRect(window, &bounds);
        HBRUSH background = CreateSolidBrush(RGB(22, 27, 34));
        FillRect(dc, &bounds, background);
        DeleteObject(background);
        SetBkMode(dc, TRANSPARENT);
        SetTextColor(dc, RGB(225, 235, 245));
        SelectObject(dc, g_bodyFont);
        RECT title = {12, 4, bounds.right - 38, 30};
        DrawTextW(dc, L"MintDesk 文件传输", -1, &title, DT_LEFT | DT_VCENTER | DT_SINGLELINE);
        RECT minimize = {bounds.right - 32, 4, bounds.right - 8, 30};
        DrawTextW(dc, g_dropZoneMinimized ? L"+" : L"-", -1, &minimize, DT_CENTER | DT_VCENTER | DT_SINGLELINE);
        if (!g_dropZoneMinimized) {
            HPEN border = CreatePen(PS_DASH, 2, RGB(88, 166, 255));
            HGDIOBJ oldPen = SelectObject(dc, border);
            HGDIOBJ oldBrush = SelectObject(dc, GetStockObject(HOLLOW_BRUSH));
            Rectangle(dc, 10, 44, 272, bounds.bottom - 10);
            SelectObject(dc, oldBrush);
            SelectObject(dc, oldPen);
            DeleteObject(border);
            RECT uploadText = {22, 76, 260, bounds.bottom - 24};
            DrawTextW(dc, L"拖到这里上传文件\n\n大文件和小文件都支持", -1, &uploadText,
                      DT_CENTER | DT_VCENTER | DT_WORDBREAK);
            RECT rightTitle = {294, 48, bounds.right - 12, 72};
            DrawTextW(dc, L"平板发来的文件", -1, &rightTitle, DT_LEFT | DT_VCENTER | DT_SINGLELINE);
            if (g_incomingOffers.empty()) {
                RECT empty = {294, 88, bounds.right - 12, 130};
                DrawTextW(dc, L"暂无待下载文件", -1, &empty, DT_LEFT | DT_VCENTER | DT_SINGLELINE);
            } else {
                for (int visible = 0; visible < 3; ++visible) {
                    const int index = g_offerScroll + visible;
                    if (index >= static_cast<int>(g_incomingOffers.size())) {
                        break;
                    }
                    const int top = 78 + visible * 52;
                    RECT name = {294, top, bounds.right - 120, top + 24};
                    DrawTextW(dc, g_incomingOffers[index].name.c_str(), -1, &name,
                              DT_LEFT | DT_VCENTER | DT_SINGLELINE | DT_END_ELLIPSIS);
                    RECT size = {294, top + 22, bounds.right - 120, top + 46};
                    const auto sizeText = FormatBytes(g_incomingOffers[index].size);
                    DrawTextW(dc, sizeText.c_str(), -1, &size, DT_LEFT | DT_VCENTER | DT_SINGLELINE);
                }
            }
        }
        EndPaint(window, &paint);
        return 0;
    }
    case WM_ERASEBKGND:
        return 1;
    case WM_COMMAND:
        if (LOWORD(wParam) >= kDownloadButtonBase &&
            LOWORD(wParam) < kDownloadButtonBase + 3 &&
            HIWORD(wParam) == BN_CLICKED) {
            AcceptIncomingOffer(static_cast<size_t>(g_offerScroll + LOWORD(wParam) - kDownloadButtonBase));
            return 0;
        }
        return 0;
    default:
        return DefWindowProcW(window, message, wParam, lParam);
    }
}

void DrawButton(const DRAWITEMSTRUCT* item) {
    const bool enabled = IsWindowEnabled(item->hwndItem) != FALSE;
    const bool pressed = (item->itemState & ODS_SELECTED) != 0;
    HBRUSH brush = CreateSolidBrush(!enabled ? RGB(48, 54, 61) : pressed ? RGB(48, 126, 204) : RGB(44, 96, 150));
    FillRect(item->hDC, &item->rcItem, brush);
    DeleteObject(brush);
    SetBkMode(item->hDC, TRANSPARENT);
    SetTextColor(item->hDC, enabled ? RGB(240, 246, 252) : RGB(139, 148, 158));
    wchar_t text[128]{};
    GetWindowTextW(item->hwndItem, text, 128);
    DrawTextW(item->hDC, text, -1, const_cast<RECT*>(&item->rcItem), DT_CENTER | DT_VCENTER | DT_SINGLELINE);
}

LRESULT CALLBACK WindowProc(HWND window, UINT message, WPARAM wParam, LPARAM lParam) {
    switch (message) {
    case WM_CREATE: {
        g_panelBrush = CreateSolidBrush(RGB(22, 27, 34));
        g_titleFont = CreateFontW(30, 0, 0, 0, FW_BOLD, FALSE, FALSE, FALSE, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");
        g_bodyFont = CreateFontW(16, 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE, DEFAULT_CHARSET, 0, 0, CLEARTYPE_QUALITY, 0, L"Segoe UI");

        auto makeStatic = [&](const wchar_t* text, int x, int y, int width, int height, HFONT font) {
            HWND control = CreateWindowW(L"STATIC", text, WS_CHILD | WS_VISIBLE, x, y, width, height, window, nullptr, nullptr, nullptr);
            SendMessageW(control, WM_SETFONT, reinterpret_cast<WPARAM>(font), TRUE);
            return control;
        };
        auto makeButton = [&](const wchar_t* text, int id, int x, int y, int width) {
            HWND control = CreateWindowW(L"BUTTON", text, WS_CHILD | WS_VISIBLE | WS_TABSTOP | BS_OWNERDRAW, x, y, width, 42, window, reinterpret_cast<HMENU>(id), nullptr, nullptr);
            SendMessageW(control, WM_SETFONT, reinterpret_cast<WPARAM>(g_bodyFont), TRUE);
            return control;
        };

        makeStatic(L"MintDesk", 36, 30, 400, 42, g_titleFont);
        makeStatic(L"远程桌面主机", 38, 74, 400, 26, g_bodyFont);
        makeStatic(L"本机", 38, 144, 300, 30, g_bodyFont);
        g_ip = makeStatic(L"正在检测网络…", 38, 178, 700, 28, g_bodyFont);
        makeStatic(L"画面设置", 38, 224, 220, 26, g_bodyFont);
        makeStatic(L"分辨率", 38, 258, 120, 24, g_bodyFont);
        makeStatic(L"帧率", 300, 258, 120, 24, g_bodyFont);
        g_resolutionCombo = CreateWindowW(L"COMBOBOX", nullptr,
            WS_CHILD | WS_VISIBLE | WS_TABSTOP | CBS_DROPDOWNLIST | WS_VSCROLL,
            38, 282, 230, 220, window, nullptr, GetModuleHandleW(nullptr), nullptr);
        g_fpsCombo = CreateWindowW(L"COMBOBOX", nullptr,
            WS_CHILD | WS_VISIBLE | WS_TABSTOP | CBS_DROPDOWNLIST | WS_VSCROLL,
            300, 282, 150, 220, window, nullptr, GetModuleHandleW(nullptr), nullptr);
        for (const auto& option : kResolutionOptions) {
            SendMessageW(g_resolutionCombo, CB_ADDSTRING, 0, reinterpret_cast<LPARAM>(option.first.c_str()));
        }
        for (const auto& option : kFrameRateOptions) {
            SendMessageW(g_fpsCombo, CB_ADDSTRING, 0, reinterpret_cast<LPARAM>(option.c_str()));
        }
        SendMessageW(g_resolutionCombo, WM_SETFONT, reinterpret_cast<WPARAM>(g_bodyFont), TRUE);
        SendMessageW(g_fpsCombo, WM_SETFONT, reinterpret_cast<WPARAM>(g_bodyFont), TRUE);
        g_status = makeStatic(L"主机未启动", 38, 320, 700, 30, g_bodyFont);
        makeButton(L"应用画面设置", kApplyVideoButton, 480, 278, 230);
        g_dropZone = CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_TOPMOST, L"MintDeskDropZone", nullptr,
                                     WS_POPUP | WS_BORDER,
                                     0, 0, 540, 240, nullptr, nullptr, GetModuleHandleW(nullptr), nullptr);
        g_start = makeButton(L"启动主机", kStartButton, 38, 368, 150);
        g_stop = makeButton(L"停止", kStopButton, 202, 368, 120);
        g_filePanelToggle = makeButton(L"隐藏文件栏", kToggleFilePanelButton, 338, 368, 180);
        makeButton(L"打开接收文件夹", kFilesButton, 38, 444, 210);
        makeButton(L"打开配置", kConfigButton, 264, 444, 150);
        makeButton(L"刷新状态", kRefreshButton, 430, 444, 120);
        makeButton(L"检查更新", kUpdateButton, 568, 444, 150);
        makeStatic(L"更改画面设置会重启视频服务，请在平板重新连接。", 38, 510, 700, 30, g_bodyFont);
        LoadVideoSettingsIntoControls();
        SetTimer(window, kTimerId, 1000, nullptr);
        RefreshUi();
        return 0;
    }
    case WM_TIMER:
        RefreshUi();
        return 0;
    case WM_SIZE:
        if (wParam == SIZE_MINIMIZED) {
            HideToTray(window);
            return 0;
        }
        break;
    case kExitMessage:
        ExitApplication(window);
        return 0;
    case kTrayMessage:
        if (lParam == WM_LBUTTONUP || lParam == WM_LBUTTONDBLCLK) {
            RestoreFromTray(window);
            return 0;
        }
        if (lParam == WM_RBUTTONUP || lParam == WM_CONTEXTMENU) {
            ShowTrayMenu(window);
            return 0;
        }
        break;
    case WM_DROPFILES: {
        QueueDroppedFiles(reinterpret_cast<HDROP>(wParam));
        return 0;
    }
    case kStatusMessage: {
        auto* status = reinterpret_cast<std::wstring*>(lParam);
        if (status) {
            SetStatus(*status);
            delete status;
        }
        return 0;
    }
    case kUpdateFinishedMessage: {
        auto* status = reinterpret_cast<std::wstring*>(lParam);
        if (status) {
            g_updateRunning = false;
            EnableWindow(GetDlgItem(window, kUpdateButton), TRUE);
            SetStatus(*status);
            delete status;
        }
        return 0;
    }
    case WM_COMMAND:
        switch (LOWORD(wParam)) {
        case kTrayOpenCommand: RestoreFromTray(window); return 0;
        case kTrayExitCommand: ExitApplication(window); return 0;
        case kStartButton: StartHost(); return 0;
        case kStopButton: StopHost(); return 0;
        case kToggleFilePanelButton: ToggleFilePanel(); return 0;
        case kFilesButton: OpenPath(ReceivedDirectory()); return 0;
        case kConfigButton: {
            const auto config = AppDirectory() / L"MintDeskHost.ini";
            if (!std::filesystem::exists(config)) {
                WritePrivateProfileStringW(L"MintDesk", L"resolution", L"native", config.c_str());
                WritePrivateProfileStringW(L"MintDesk", L"fps", L"60", config.c_str());
            }
            ShellExecuteW(nullptr, L"open", config.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
            return 0;
        }
        case kRefreshButton: RefreshUi(); return 0;
        case kUpdateButton: CheckForUpdates(window); return 0;
        case kApplyVideoButton: ApplyVideoSettings(); return 0;
        default: break;
        }
        break;
    case WM_DRAWITEM:
        DrawButton(reinterpret_cast<DRAWITEMSTRUCT*>(lParam));
        return TRUE;
    case WM_CTLCOLORSTATIC:
        SetBkMode(reinterpret_cast<HDC>(wParam), TRANSPARENT);
        SetTextColor(reinterpret_cast<HDC>(wParam), RGB(201, 209, 217));
        return reinterpret_cast<LRESULT>(g_panelBrush);
    case WM_CLOSE:
        HideToTray(window);
        return 0;
    case WM_DESTROY:
        RemoveTrayIcon();
        StopHost();
        if (g_dropZone) {
            DestroyWindow(g_dropZone);
            g_dropZone = nullptr;
        }
        KillTimer(window, kTimerId);
        DeleteObject(g_titleFont);
        DeleteObject(g_bodyFont);
        DeleteObject(g_panelBrush);
        PostQuitMessage(0);
        return 0;
    default:
        return DefWindowProcW(window, message, wParam, lParam);
    }
    return DefWindowProcW(window, message, wParam, lParam);
}
}

int WINAPI WinMain(HINSTANCE instance, HINSTANCE, LPSTR, int showCommand) {
    const wchar_t className[] = L"MintDeskHostAppWindow";
    const wchar_t dropZoneClass[] = L"MintDeskDropZone";
    WNDCLASSW windowClass{};
    windowClass.hInstance = instance;
    windowClass.lpfnWndProc = WindowProc;
    windowClass.lpszClassName = className;
    windowClass.hCursor = LoadCursorW(nullptr, MAKEINTRESOURCEW(32512));
    windowClass.hbrBackground = CreateSolidBrush(RGB(13, 17, 23));
    RegisterClassW(&windowClass);
    WNDCLASSW dropZoneWindowClass{};
    dropZoneWindowClass.hInstance = instance;
    dropZoneWindowClass.lpfnWndProc = DropZoneProc;
    dropZoneWindowClass.lpszClassName = dropZoneClass;
    dropZoneWindowClass.hCursor = LoadCursorW(nullptr, MAKEINTRESOURCEW(32512));
    dropZoneWindowClass.hbrBackground = CreateSolidBrush(RGB(30, 39, 50));
    RegisterClassW(&dropZoneWindowClass);

    HWND window = CreateWindowExW(
        0,
        className,
        L"MintDesk Host",
        WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX,
        CW_USEDEFAULT,
        CW_USEDEFAULT,
        780,
        620,
        nullptr,
        nullptr,
        instance,
        nullptr
    );
    if (!window) {
        return 1;
    }

    ShowWindow(window, showCommand);
    UpdateWindow(window);
    if (g_dropZone) {
        RECT hostBounds{};
        GetWindowRect(window, &hostBounds);
        SetWindowPos(g_dropZone, HWND_TOPMOST, hostBounds.right - 565, hostBounds.top + 120,
                     540, 240, SWP_SHOWWINDOW | SWP_NOACTIVATE);
    }
    MSG message{};
    while (GetMessageW(&message, nullptr, 0, 0) > 0) {
        TranslateMessage(&message);
        DispatchMessageW(&message);
    }
    return static_cast<int>(message.wParam);
}
