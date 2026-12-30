/**
 * Audiobook Streamer — Lightweight Native Windows SMTC (System Media Transport Controls) Bridge
 *
 * Uses WinRT COM ABI directly (no external C++/WinRT SDK headers required), so this single file
 * compiles cleanly with both MSVC (cl.exe) and MinGW-w64 (g++.exe).
 *
 * Architecture:
 * - Activates `Windows.Media.Playback.MediaPlayer` and keeps a strong reference alive for the
 *   entire session so SMTC works reliably even when the app window is hidden/minimized to tray.
 * - Disables `CommandManager` auto-handling and drives `SystemMediaTransportControls` manually:
 *   playback status, title, artist/chapter subtitle, album title, cover thumbnail (synchronously
 *   via `shcore.dll!CreateRandomAccessStreamOnFile`), timeline progress, and hardware/OSD media
 *   buttons (`Play`, `Pause`, `Stop`, `Next`, `Previous`, `Rewind`, `FastForward`, `Seek`).
 */

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <unknwn.h>
#include <stdint.h>
#include <wchar.h>
#include <atomic>
#include <string>

#ifdef _MSC_VER
#define SMTC_EXPORT extern "C" __declspec(dllexport)
#define SMTC_CALL __stdcall
#else
#define SMTC_EXPORT extern "C" __declspec(dllexport)
#define SMTC_CALL __stdcall
#endif

// -----------------------------------------------------------------------------
// WinRT Fundamental Types & Dynamic Function Pointers (combase.dll & shcore.dll)
// -----------------------------------------------------------------------------

typedef void* HSTRING;
typedef struct EventRegistrationToken { int64_t value; } EventRegistrationToken;
typedef struct TimeSpan { int64_t Duration; } TimeSpan; // 100-nanosecond ticks

enum RO_INIT_TYPE_LOCAL {
    RO_INIT_SINGLETHREADED_LOCAL = 0,
    RO_INIT_MULTITHREADED_LOCAL = 1
};

enum TrustLevel_Local {
    BaseTrust_Local = 0,
    PartialTrust_Local = 1,
    FullTrust_Local = 2
};

// Windows.Media enums (exact WinRT ABI values)
enum MediaPlaybackStatus_Local {
    MPS_Closed   = 0,
    MPS_Changing = 1,
    MPS_Stopped  = 2,
    MPS_Playing  = 3,
    MPS_Paused   = 4
};

enum MediaPlaybackType_Local {
    MPT_Unknown = 0,
    MPT_Music   = 1,
    MPT_Video   = 2,
    MPT_Image   = 3
};

// IInspectable (WinRT base interface)
struct IInspectableLocal : public IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetIids(ULONG* iidCount, IID** iids) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetRuntimeClassName(HSTRING* className) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetTrustLevel(TrustLevel_Local* trustLevel) = 0;
};

// Verified WinRT IIDs from C:\Windows\System32\WinMetadata\Windows.Media.winmd & Windows.Storage.winmd
static const GUID IID_IUnknownLocal =
    { 0x00000000, 0x0000, 0x0000, { 0xC0, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x46 } };
static const GUID IID_IInspectableLocal =
    { 0xAF86E2E0, 0xB12D, 0x4C6A, { 0x9C, 0x5A, 0xD7, 0xAA, 0x65, 0x10, 0x1E, 0x90 } };
static const GUID IID_IAgileObjectLocal =
    { 0x94EA2B94, 0xE9CC, 0x49E0, { 0xC0, 0xFF, 0xEE, 0x64, 0xCA, 0x8F, 0x5B, 0x90 } };
static const GUID IID_IMediaPlayer2 =
    { 0x3C841218, 0x2123, 0x4FC5, { 0x90, 0x82, 0x2F, 0x88, 0x3F, 0x77, 0xBD, 0xF5 } };
static const GUID IID_IMediaPlayer3 =
    { 0xEE0660DA, 0x031B, 0x4FEB, { 0xBD, 0x9B, 0x92, 0xE0, 0xA0, 0xA8, 0xD2, 0x99 } };
static const GUID IID_IMediaPlaybackCommandManager =
    { 0x5ACEE5A6, 0x5CB6, 0x4A5A, { 0x85, 0x21, 0xCC, 0x86, 0xB1, 0xC1, 0xED, 0x37 } };
static const GUID IID_ISystemMediaTransportControls =
    { 0x99FA3FF4, 0x1742, 0x42A6, { 0x90, 0x2E, 0x08, 0x7D, 0x41, 0xF9, 0x65, 0xEC } };
static const GUID IID_ISystemMediaTransportControls2 =
    { 0xEA98D2F6, 0x7F3C, 0x4AF2, { 0xA5, 0x86, 0x72, 0x88, 0x98, 0x08, 0xEF, 0xB1 } };
static const GUID IID_ISystemMediaTransportControlsDisplayUpdater =
    { 0x8ABBC53E, 0xFA55, 0x4ECF, { 0xAD, 0x8E, 0xC9, 0x84, 0xE5, 0xDD, 0x15, 0x50 } };
static const GUID IID_IMusicDisplayProperties =
    { 0x6BBF0C59, 0xD0A0, 0x4D26, { 0x92, 0xA0, 0xF9, 0x78, 0xE1, 0xD1, 0x8E, 0x7B } };
static const GUID IID_IMusicDisplayProperties2 =
    { 0x00368462, 0x97D3, 0x44B9, { 0xB0, 0x0F, 0x00, 0x8A, 0xFC, 0xEF, 0xAF, 0x18 } };
static const GUID IID_ISystemMediaTransportControlsTimelineProperties =
    { 0x5125316A, 0xC3A2, 0x475B, { 0x85, 0x07, 0x93, 0x53, 0x4D, 0xC8, 0x8F, 0x15 } };
static const GUID IID_IRandomAccessStream =
    { 0x905A0FE1, 0xBC53, 0x11DF, { 0x8C, 0x49, 0x00, 0x1E, 0x4F, 0xC6, 0x86, 0xDA } };
static const GUID IID_IRandomAccessStreamReferenceStatics =
    { 0x857309DC, 0x3FBF, 0x4E7D, { 0x98, 0x6F, 0xEF, 0x3B, 0x1A, 0x07, 0xA9, 0x64 } };

// Parameterized WinRT TypedEventHandler IIDs (verified RFC 4122 UUIDv5)
static const GUID IID_TypedEventHandler_ButtonPressed =
    { 0x0557E996, 0x7B23, 0x5BAE, { 0xAA, 0x81, 0xEA, 0x0D, 0x67, 0x11, 0x43, 0xA4 } };
static const GUID IID_TypedEventHandler_PositionChange =
    { 0x44E34F15, 0xBDC0, 0x50A7, { 0xAC, 0xE4, 0x39, 0xE9, 0x1F, 0xB7, 0x53, 0xF1 } };

// -----------------------------------------------------------------------------
// WinRT COM Interface Definitions (exact vtable slot ordering)
// -----------------------------------------------------------------------------

struct IMusicDisplayPropertiesLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_Title(HSTRING* value) = 0;           // [6]
    virtual HRESULT STDMETHODCALLTYPE put_Title(HSTRING value) = 0;            // [7]
    virtual HRESULT STDMETHODCALLTYPE get_AlbumArtist(HSTRING* value) = 0;     // [8]
    virtual HRESULT STDMETHODCALLTYPE put_AlbumArtist(HSTRING value) = 0;      // [9]
    virtual HRESULT STDMETHODCALLTYPE get_Artist(HSTRING* value) = 0;          // [10]
    virtual HRESULT STDMETHODCALLTYPE put_Artist(HSTRING value) = 0;           // [11]
};

struct IMusicDisplayProperties2Local : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_AlbumTitle(HSTRING* value) = 0;      // [6]
    virtual HRESULT STDMETHODCALLTYPE put_AlbumTitle(HSTRING value) = 0;       // [7]
};

struct ISystemMediaTransportControlsDisplayUpdaterLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_Type(int* value) = 0;                // [6]
    virtual HRESULT STDMETHODCALLTYPE put_Type(int value) = 0;                 // [7]
    virtual HRESULT STDMETHODCALLTYPE get_AppMediaId(HSTRING* value) = 0;      // [8]
    virtual HRESULT STDMETHODCALLTYPE put_AppMediaId(HSTRING value) = 0;       // [9]
    virtual HRESULT STDMETHODCALLTYPE get_Thumbnail(IUnknown** value) = 0;     // [10]
    virtual HRESULT STDMETHODCALLTYPE put_Thumbnail(IUnknown* value) = 0;      // [11]
    virtual HRESULT STDMETHODCALLTYPE get_MusicProperties(IMusicDisplayPropertiesLocal** value) = 0; // [12]
    virtual HRESULT STDMETHODCALLTYPE get_VideoProperties(IUnknown** value) = 0; // [13]
    virtual HRESULT STDMETHODCALLTYPE get_ImageProperties(IUnknown** value) = 0; // [14]
    virtual HRESULT STDMETHODCALLTYPE CopyFromFileAsync(int type, IUnknown* source, IUnknown** op) = 0; // [15]
    virtual HRESULT STDMETHODCALLTYPE ClearAll() = 0;                          // [16]
    virtual HRESULT STDMETHODCALLTYPE Update() = 0;                            // [17]
};

struct ISystemMediaTransportControlsButtonPressedEventArgsLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_Button(int* value) = 0;              // [6]
};

struct IPlaybackPositionChangeRequestedEventArgsLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_RequestedPlaybackPosition(TimeSpan* value) = 0; // [6]
};

struct ISystemMediaTransportControlsTimelinePropertiesLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_StartTime(TimeSpan* value) = 0;      // [6]
    virtual HRESULT STDMETHODCALLTYPE put_StartTime(TimeSpan value) = 0;       // [7]
    virtual HRESULT STDMETHODCALLTYPE get_EndTime(TimeSpan* value) = 0;        // [8]
    virtual HRESULT STDMETHODCALLTYPE put_EndTime(TimeSpan value) = 0;         // [9]
    virtual HRESULT STDMETHODCALLTYPE get_MinSeekTime(TimeSpan* value) = 0;    // [10]
    virtual HRESULT STDMETHODCALLTYPE put_MinSeekTime(TimeSpan value) = 0;     // [11]
    virtual HRESULT STDMETHODCALLTYPE get_MaxSeekTime(TimeSpan* value) = 0;    // [12]
    virtual HRESULT STDMETHODCALLTYPE put_MaxSeekTime(TimeSpan value) = 0;     // [13]
    virtual HRESULT STDMETHODCALLTYPE get_Position(TimeSpan* value) = 0;       // [14]
    virtual HRESULT STDMETHODCALLTYPE put_Position(TimeSpan value) = 0;        // [15]
};

struct ISystemMediaTransportControlsLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_PlaybackStatus(int* value) = 0;      // [6]
    virtual HRESULT STDMETHODCALLTYPE put_PlaybackStatus(int value) = 0;       // [7]
    virtual HRESULT STDMETHODCALLTYPE get_DisplayUpdater(ISystemMediaTransportControlsDisplayUpdaterLocal** value) = 0; // [8]
    virtual HRESULT STDMETHODCALLTYPE get_SoundLevel(int* value) = 0;          // [9]
    virtual HRESULT STDMETHODCALLTYPE get_IsEnabled(boolean* value) = 0;       // [10]
    virtual HRESULT STDMETHODCALLTYPE put_IsEnabled(boolean value) = 0;        // [11]
    virtual HRESULT STDMETHODCALLTYPE get_IsPlayEnabled(boolean* value) = 0;   // [12]
    virtual HRESULT STDMETHODCALLTYPE put_IsPlayEnabled(boolean value) = 0;    // [13]
    virtual HRESULT STDMETHODCALLTYPE get_IsStopEnabled(boolean* value) = 0;   // [14]
    virtual HRESULT STDMETHODCALLTYPE put_IsStopEnabled(boolean value) = 0;    // [15]
    virtual HRESULT STDMETHODCALLTYPE get_IsPauseEnabled(boolean* value) = 0;  // [16]
    virtual HRESULT STDMETHODCALLTYPE put_IsPauseEnabled(boolean value) = 0;   // [17]
    virtual HRESULT STDMETHODCALLTYPE get_IsRecordEnabled(boolean* value) = 0; // [18]
    virtual HRESULT STDMETHODCALLTYPE put_IsRecordEnabled(boolean value) = 0;  // [19]
    virtual HRESULT STDMETHODCALLTYPE get_IsFastForwardEnabled(boolean* value) = 0; // [20]
    virtual HRESULT STDMETHODCALLTYPE put_IsFastForwardEnabled(boolean value) = 0;  // [21]
    virtual HRESULT STDMETHODCALLTYPE get_IsRewindEnabled(boolean* value) = 0;      // [22]
    virtual HRESULT STDMETHODCALLTYPE put_IsRewindEnabled(boolean value) = 0;       // [23]
    virtual HRESULT STDMETHODCALLTYPE get_IsPreviousEnabled(boolean* value) = 0;    // [24]
    virtual HRESULT STDMETHODCALLTYPE put_IsPreviousEnabled(boolean value) = 0;     // [25]
    virtual HRESULT STDMETHODCALLTYPE get_IsNextEnabled(boolean* value) = 0;        // [26]
    virtual HRESULT STDMETHODCALLTYPE put_IsNextEnabled(boolean value) = 0;         // [27]
    virtual HRESULT STDMETHODCALLTYPE get_IsChannelUpEnabled(boolean* value) = 0;   // [28]
    virtual HRESULT STDMETHODCALLTYPE put_IsChannelUpEnabled(boolean value) = 0;    // [29]
    virtual HRESULT STDMETHODCALLTYPE get_IsChannelDownEnabled(boolean* value) = 0; // [30]
    virtual HRESULT STDMETHODCALLTYPE put_IsChannelDownEnabled(boolean value) = 0;  // [31]
    virtual HRESULT STDMETHODCALLTYPE add_ButtonPressed(IUnknown* handler, EventRegistrationToken* token) = 0; // [32]
    virtual HRESULT STDMETHODCALLTYPE remove_ButtonPressed(EventRegistrationToken token) = 0; // [33]
    virtual HRESULT STDMETHODCALLTYPE add_PropertyChanged(IUnknown* handler, EventRegistrationToken* token) = 0; // [34]
    virtual HRESULT STDMETHODCALLTYPE remove_PropertyChanged(EventRegistrationToken token) = 0; // [35]
};

struct ISystemMediaTransportControls2Local : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_AutoRepeatMode(int* value) = 0;      // [6]
    virtual HRESULT STDMETHODCALLTYPE put_AutoRepeatMode(int value) = 0;       // [7]
    virtual HRESULT STDMETHODCALLTYPE get_ShuffleEnabled(boolean* value) = 0;  // [8]
    virtual HRESULT STDMETHODCALLTYPE put_ShuffleEnabled(boolean value) = 0;   // [9]
    virtual HRESULT STDMETHODCALLTYPE get_PlaybackRate(double* value) = 0;     // [10]
    virtual HRESULT STDMETHODCALLTYPE put_PlaybackRate(double value) = 0;      // [11]
    virtual HRESULT STDMETHODCALLTYPE UpdateTimelineProperties(ISystemMediaTransportControlsTimelinePropertiesLocal* props) = 0; // [12]
    virtual HRESULT STDMETHODCALLTYPE add_PlaybackPositionChangeRequested(IUnknown* handler, EventRegistrationToken* token) = 0; // [13]
    virtual HRESULT STDMETHODCALLTYPE remove_PlaybackPositionChangeRequested(EventRegistrationToken token) = 0; // [14]
};

struct IMediaPlaybackCommandManagerLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_IsEnabled(boolean* value) = 0;       // [6]
    virtual HRESULT STDMETHODCALLTYPE put_IsEnabled(boolean value) = 0;        // [7]
};

struct IMediaPlayer2Local : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE get_SystemMediaTransportControls(ISystemMediaTransportControlsLocal** value) = 0; // [6]
};

struct IMediaPlayer3Local : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE add_IsMutedChanged(IUnknown*, EventRegistrationToken*) = 0;     // [6]
    virtual HRESULT STDMETHODCALLTYPE remove_IsMutedChanged(EventRegistrationToken) = 0;              // [7]
    virtual HRESULT STDMETHODCALLTYPE add_SourceChanged(IUnknown*, EventRegistrationToken*) = 0;      // [8]
    virtual HRESULT STDMETHODCALLTYPE remove_SourceChanged(EventRegistrationToken) = 0;               // [9]
    virtual HRESULT STDMETHODCALLTYPE get_AudioBalance(double*) = 0;                                  // [10]
    virtual HRESULT STDMETHODCALLTYPE put_AudioBalance(double) = 0;                                   // [11]
    virtual HRESULT STDMETHODCALLTYPE get_RealTimePlayback(boolean*) = 0;                             // [12]
    virtual HRESULT STDMETHODCALLTYPE put_RealTimePlayback(boolean) = 0;                              // [13]
    virtual HRESULT STDMETHODCALLTYPE get_StereoscopicVideoRenderMode(int*) = 0;                      // [14]
    virtual HRESULT STDMETHODCALLTYPE put_StereoscopicVideoRenderMode(int) = 0;                       // [15]
    virtual HRESULT STDMETHODCALLTYPE get_BreakManager(IUnknown**) = 0;                               // [16]
    virtual HRESULT STDMETHODCALLTYPE get_CommandManager(IMediaPlaybackCommandManagerLocal** value) = 0; // [17]
};

struct IRandomAccessStreamReferenceStaticsLocal : public IInspectableLocal {
    virtual HRESULT STDMETHODCALLTYPE CreateFromFile(IUnknown* file, IUnknown** streamRef) = 0;       // [6]
    virtual HRESULT STDMETHODCALLTYPE CreateFromUri(IUnknown* uri, IUnknown** streamRef) = 0;         // [7]
    virtual HRESULT STDMETHODCALLTYPE CreateFromStream(IUnknown* stream, IUnknown** streamRef) = 0;   // [8]
};

// Dynamic combase.dll & shcore.dll function types
typedef HRESULT (WINAPI *PFN_RoInitialize)(RO_INIT_TYPE_LOCAL);
typedef void    (WINAPI *PFN_RoUninitialize)();
typedef HRESULT (WINAPI *PFN_RoActivateInstance)(HSTRING, IInspectableLocal**);
typedef HRESULT (WINAPI *PFN_RoGetActivationFactory)(HSTRING, REFIID, void**);
typedef HRESULT (WINAPI *PFN_WindowsCreateString)(const wchar_t*, UINT32, HSTRING*);
typedef HRESULT (WINAPI *PFN_WindowsDeleteString)(HSTRING);
typedef HRESULT (WINAPI *PFN_CreateRandomAccessStreamOnFile)(LPCWSTR, DWORD, REFIID, void**);

// Native callbacks registered by JVM (JNA)
typedef void (SMTC_CALL *SmtcButtonCallback)(int buttonId);
typedef void (SMTC_CALL *SmtcSeekCallback)(long long positionMs);

// -----------------------------------------------------------------------------
// Agile WinRT Event Handlers
// -----------------------------------------------------------------------------

class ButtonPressedHandler final : public IUnknown {
public:
    explicit ButtonPressedHandler(SmtcButtonCallback cb) : refCount_(1), callback_(cb) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        if (!ppv) return E_POINTER;
        if (IsEqualIID(riid, IID_IUnknownLocal) ||
            IsEqualIID(riid, IID_IAgileObjectLocal) ||
            IsEqualIID(riid, IID_TypedEventHandler_ButtonPressed)) {
            *ppv = static_cast<IUnknown*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    ULONG STDMETHODCALLTYPE AddRef() override {
        return ++refCount_;
    }

    ULONG STDMETHODCALLTYPE Release() override {
        ULONG r = --refCount_;
        if (r == 0) delete this;
        return r;
    }

    virtual HRESULT STDMETHODCALLTYPE Invoke(
        ISystemMediaTransportControlsLocal* /*sender*/,
        ISystemMediaTransportControlsButtonPressedEventArgsLocal* args
    ) {
        if (args && callback_) {
            int button = -1;
            if (SUCCEEDED(args->get_Button(&button)) && button >= 0) {
                callback_(button);
            }
        }
        return S_OK;
    }

private:
    std::atomic<ULONG> refCount_;
    SmtcButtonCallback callback_;
};

class PositionChangeHandler final : public IUnknown {
public:
    explicit PositionChangeHandler(SmtcSeekCallback cb) : refCount_(1), callback_(cb) {}

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** ppv) override {
        if (!ppv) return E_POINTER;
        if (IsEqualIID(riid, IID_IUnknownLocal) ||
            IsEqualIID(riid, IID_IAgileObjectLocal) ||
            IsEqualIID(riid, IID_TypedEventHandler_PositionChange)) {
            *ppv = static_cast<IUnknown*>(this);
            AddRef();
            return S_OK;
        }
        *ppv = nullptr;
        return E_NOINTERFACE;
    }

    ULONG STDMETHODCALLTYPE AddRef() override {
        return ++refCount_;
    }

    ULONG STDMETHODCALLTYPE Release() override {
        ULONG r = --refCount_;
        if (r == 0) delete this;
        return r;
    }

    virtual HRESULT STDMETHODCALLTYPE Invoke(
        ISystemMediaTransportControlsLocal* /*sender*/,
        IPlaybackPositionChangeRequestedEventArgsLocal* args
    ) {
        if (args && callback_) {
            TimeSpan ts{ 0 };
            if (SUCCEEDED(args->get_RequestedPlaybackPosition(&ts))) {
                long long ms = ts.Duration / 10000LL;
                if (ms < 0) ms = 0;
                callback_(ms);
            }
        }
        return S_OK;
    }

private:
    std::atomic<ULONG> refCount_;
    SmtcSeekCallback callback_;
};

// -----------------------------------------------------------------------------
// Global Session State
// -----------------------------------------------------------------------------

static CRITICAL_SECTION g_lock;
static bool g_lockReady = false;
static HMODULE g_combase = nullptr;
static HMODULE g_shcore = nullptr;

static PFN_RoInitialize g_RoInitialize = nullptr;
static PFN_RoUninitialize g_RoUninitialize = nullptr;
static PFN_RoActivateInstance g_RoActivateInstance = nullptr;
static PFN_RoGetActivationFactory g_RoGetActivationFactory = nullptr;
static PFN_WindowsCreateString g_WindowsCreateString = nullptr;
static PFN_WindowsDeleteString g_WindowsDeleteString = nullptr;
static PFN_CreateRandomAccessStreamOnFile g_CreateRandomAccessStreamOnFile = nullptr;

static bool g_initialized = false;
static bool g_roInitializedHere = false;

static IInspectableLocal* g_mediaPlayer = nullptr;
static IMediaPlaybackCommandManagerLocal* g_cmdManager = nullptr;
static ISystemMediaTransportControlsLocal* g_smtc = nullptr;
static ISystemMediaTransportControls2Local* g_smtc2 = nullptr;
static ISystemMediaTransportControlsDisplayUpdaterLocal* g_updater = nullptr;
static IRandomAccessStreamReferenceStaticsLocal* g_streamRefStatics = nullptr;

static EventRegistrationToken g_btnToken{ 0 };
static EventRegistrationToken g_posToken{ 0 };
static bool g_hasBtnToken = false;
static bool g_hasPosToken = false;
static std::wstring g_lastThumbnailPath;

static void ensureLock() {
    if (!g_lockReady) {
        InitializeCriticalSection(&g_lock);
        g_lockReady = true;
    }
}

struct ScopedHString {
    HSTRING value = nullptr;
    explicit ScopedHString(const wchar_t* s) {
        if (s && g_WindowsCreateString) {
            g_WindowsCreateString(s, static_cast<UINT32>(wcslen(s)), &value);
        }
    }
    ~ScopedHString() {
        if (value && g_WindowsDeleteString) {
            g_WindowsDeleteString(value);
        }
    }
};

template <typename T>
static void safeRelease(T*& ptr) {
    if (ptr) {
        ptr->Release();
        ptr = nullptr;
    }
}

static bool loadWinRtFunctions() {
    if (g_combase) return true;
    g_combase = LoadLibraryW(L"combase.dll");
    if (!g_combase) return false;

    g_RoInitialize = reinterpret_cast<PFN_RoInitialize>(GetProcAddress(g_combase, "RoInitialize"));
    g_RoUninitialize = reinterpret_cast<PFN_RoUninitialize>(GetProcAddress(g_combase, "RoUninitialize"));
    g_RoActivateInstance = reinterpret_cast<PFN_RoActivateInstance>(GetProcAddress(g_combase, "RoActivateInstance"));
    g_RoGetActivationFactory = reinterpret_cast<PFN_RoGetActivationFactory>(GetProcAddress(g_combase, "RoGetActivationFactory"));
    g_WindowsCreateString = reinterpret_cast<PFN_WindowsCreateString>(GetProcAddress(g_combase, "WindowsCreateString"));
    g_WindowsDeleteString = reinterpret_cast<PFN_WindowsDeleteString>(GetProcAddress(g_combase, "WindowsDeleteString"));

    g_shcore = LoadLibraryW(L"shcore.dll");
    if (g_shcore) {
        g_CreateRandomAccessStreamOnFile = reinterpret_cast<PFN_CreateRandomAccessStreamOnFile>(
            GetProcAddress(g_shcore, "CreateRandomAccessStreamOnFile")
        );
    }

    return g_RoInitialize && g_RoActivateInstance && g_RoGetActivationFactory &&
           g_WindowsCreateString && g_WindowsDeleteString;
}

static void cleanupUnlocked() {
    if (g_smtc && g_hasBtnToken) {
        g_smtc->remove_ButtonPressed(g_btnToken);
        g_hasBtnToken = false;
    }
    if (g_smtc2 && g_hasPosToken) {
        g_smtc2->remove_PlaybackPositionChangeRequested(g_posToken);
        g_hasPosToken = false;
    }
    if (g_updater) {
        g_updater->ClearAll();
        g_updater->Update();
    }
    if (g_smtc) {
        g_smtc->put_PlaybackStatus(MPS_Closed);
        g_smtc->put_IsEnabled(0);
    }
    safeRelease(g_streamRefStatics);
    safeRelease(g_updater);
    safeRelease(g_smtc2);
    safeRelease(g_smtc);
    safeRelease(g_cmdManager);
    safeRelease(g_mediaPlayer);
    g_lastThumbnailPath.clear();
    g_initialized = false;
    if (g_roInitializedHere && g_RoUninitialize) {
        g_RoUninitialize();
        g_roInitializedHere = false;
    }
}

// -----------------------------------------------------------------------------
// Exported C ABI
// -----------------------------------------------------------------------------

SMTC_EXPORT int SMTC_CALL smtc_init(SmtcButtonCallback onButton, SmtcSeekCallback onSeek) {
    ensureLock();
    EnterCriticalSection(&g_lock);

    if (g_initialized) {
        LeaveCriticalSection(&g_lock);
        return 0;
    }

    if (!loadWinRtFunctions()) {
        LeaveCriticalSection(&g_lock);
        return -1;
    }

    HRESULT hr = g_RoInitialize(RO_INIT_MULTITHREADED_LOCAL);
    if (SUCCEEDED(hr)) {
        g_roInitializedHere = true;
    } else if (hr != RPC_E_CHANGED_MODE) {
        LeaveCriticalSection(&g_lock);
        return static_cast<int>(hr);
    }

    // 1. Activate Windows.Media.Playback.MediaPlayer (works with no HWND / minimized to tray)
    ScopedHString mpClass(L"Windows.Media.Playback.MediaPlayer");
    hr = g_RoActivateInstance(mpClass.value, &g_mediaPlayer);
    if (FAILED(hr) || !g_mediaPlayer) {
        cleanupUnlocked();
        LeaveCriticalSection(&g_lock);
        return static_cast<int>(hr);
    }

    // 2. Disable MediaPlayer's built-in CommandManager so manual SMTC state is authoritative
    IMediaPlayer3Local* mp3 = nullptr;
    if (SUCCEEDED(g_mediaPlayer->QueryInterface(IID_IMediaPlayer3, reinterpret_cast<void**>(&mp3))) && mp3) {
        if (SUCCEEDED(mp3->get_CommandManager(&g_cmdManager)) && g_cmdManager) {
            g_cmdManager->put_IsEnabled(0);
        }
        mp3->Release();
    }

    // 3. Obtain SystemMediaTransportControls + SMTC2 + DisplayUpdater
    IMediaPlayer2Local* mp2 = nullptr;
    hr = g_mediaPlayer->QueryInterface(IID_IMediaPlayer2, reinterpret_cast<void**>(&mp2));
    if (FAILED(hr) || !mp2) {
        cleanupUnlocked();
        LeaveCriticalSection(&g_lock);
        return static_cast<int>(hr);
    }
    hr = mp2->get_SystemMediaTransportControls(&g_smtc);
    mp2->Release();
    if (FAILED(hr) || !g_smtc) {
        cleanupUnlocked();
        LeaveCriticalSection(&g_lock);
        return static_cast<int>(hr);
    }

    g_smtc->QueryInterface(IID_ISystemMediaTransportControls2, reinterpret_cast<void**>(&g_smtc2));
    g_smtc->get_DisplayUpdater(&g_updater);

    // Optional thumbnail factory (Windows.Storage.Streams.RandomAccessStreamReference)
    ScopedHString rasClass(L"Windows.Storage.Streams.RandomAccessStreamReference");
    g_RoGetActivationFactory(
        rasClass.value,
        IID_IRandomAccessStreamReferenceStatics,
        reinterpret_cast<void**>(&g_streamRefStatics)
    );

    // 4. Register hardware & OSD button handler
    if (onButton) {
        auto* handler = new ButtonPressedHandler(onButton);
        HRESULT btnHr = g_smtc->add_ButtonPressed(handler, &g_btnToken);
        handler->Release();
        if (SUCCEEDED(btnHr)) {
            g_hasBtnToken = true;
        }
    }

    // 5. Register timeline seek handler (Windows 11 Quick Settings progress scrubber)
    if (onSeek && g_smtc2) {
        auto* handler = new PositionChangeHandler(onSeek);
        HRESULT posHr = g_smtc2->add_PlaybackPositionChangeRequested(handler, &g_posToken);
        handler->Release();
        if (SUCCEEDED(posHr)) {
            g_hasPosToken = true;
        }
    }

    // Start disabled/closed until a book actually loads
    g_smtc->put_IsEnabled(0);
    g_smtc->put_PlaybackStatus(MPS_Closed);

    g_initialized = true;
    LeaveCriticalSection(&g_lock);
    return 0;
}

SMTC_EXPORT void SMTC_CALL smtc_set_enabled(int enabled) {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (g_initialized && g_smtc) {
        g_smtc->put_IsEnabled(enabled ? 1 : 0);
    }
    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_set_playback_status(int status) {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (g_initialized && g_smtc) {
        if (status < MPS_Closed || status > MPS_Paused) status = MPS_Stopped;
        g_smtc->put_PlaybackStatus(status);
    }
    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_set_controls(
    int canPlay,
    int canPause,
    int canStop,
    int canPrevious,
    int canNext,
    int canRewind,
    int canFastForward
) {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (g_initialized && g_smtc) {
        g_smtc->put_IsPlayEnabled(canPlay ? 1 : 0);
        g_smtc->put_IsPauseEnabled(canPause ? 1 : 0);
        g_smtc->put_IsStopEnabled(canStop ? 1 : 0);
        g_smtc->put_IsPreviousEnabled(canPrevious ? 1 : 0);
        g_smtc->put_IsNextEnabled(canNext ? 1 : 0);
        g_smtc->put_IsRewindEnabled(canRewind ? 1 : 0);
        g_smtc->put_IsFastForwardEnabled(canFastForward ? 1 : 0);
    }
    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_update_metadata(
    const wchar_t* title,
    const wchar_t* artist,
    const wchar_t* albumTitle,
    const wchar_t* thumbnailPath
) {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (!g_initialized || !g_updater) {
        LeaveCriticalSection(&g_lock);
        return;
    }

    g_updater->put_Type(MPT_Music);

    IMusicDisplayPropertiesLocal* music = nullptr;
    if (SUCCEEDED(g_updater->get_MusicProperties(&music)) && music) {
        ScopedHString hTitle(title ? title : L"");
        ScopedHString hArtist(artist ? artist : L"");
        music->put_Title(hTitle.value);
        music->put_Artist(hArtist.value);

        IMusicDisplayProperties2Local* music2 = nullptr;
        if (SUCCEEDED(music->QueryInterface(IID_IMusicDisplayProperties2, reinterpret_cast<void**>(&music2))) && music2) {
            ScopedHString hAlbum(albumTitle ? albumTitle : L"");
            music2->put_AlbumTitle(hAlbum.value);
            music2->Release();
        }
        music->Release();
    }

    // Update book cover thumbnail synchronously when file path changes
    std::wstring nextThumb = (thumbnailPath && thumbnailPath[0] != L'\0') ? thumbnailPath : L"";
    if (nextThumb != g_lastThumbnailPath) {
        if (nextThumb.empty()) {
            g_updater->put_Thumbnail(nullptr);
            g_lastThumbnailPath.clear();
        } else if (g_CreateRandomAccessStreamOnFile && g_streamRefStatics) {
            IUnknown* stream = nullptr;
            // FileAccessMode_Read == 0
            HRESULT hr = g_CreateRandomAccessStreamOnFile(
                nextThumb.c_str(),
                0,
                IID_IRandomAccessStream,
                reinterpret_cast<void**>(&stream)
            );
            if (SUCCEEDED(hr) && stream) {
                IUnknown* streamRef = nullptr;
                if (SUCCEEDED(g_streamRefStatics->CreateFromStream(stream, &streamRef)) && streamRef) {
                    g_updater->put_Thumbnail(streamRef);
                    streamRef->Release();
                    g_lastThumbnailPath = nextThumb;
                }
                stream->Release();
            }
        }
    }

    g_updater->Update();
    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_update_timeline(
    long long startMs,
    long long endMs,
    long long positionMs
) {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (!g_initialized || !g_smtc2 || !g_RoActivateInstance) {
        LeaveCriticalSection(&g_lock);
        return;
    }

    if (endMs <= startMs) {
        LeaveCriticalSection(&g_lock);
        return;
    }

    IInspectableLocal* raw = nullptr;
    ScopedHString tlClass(L"Windows.Media.SystemMediaTransportControlsTimelineProperties");
    if (SUCCEEDED(g_RoActivateInstance(tlClass.value, &raw)) && raw) {
        ISystemMediaTransportControlsTimelinePropertiesLocal* tl = nullptr;
        if (SUCCEEDED(raw->QueryInterface(IID_ISystemMediaTransportControlsTimelineProperties, reinterpret_cast<void**>(&tl))) && tl) {
            long long clampedPos = positionMs;
            if (clampedPos < startMs) clampedPos = startMs;
            if (clampedPos > endMs) clampedPos = endMs;

            const long long TICKS_PER_MS = 10000LL;
            tl->put_StartTime(TimeSpan{ startMs * TICKS_PER_MS });
            tl->put_EndTime(TimeSpan{ endMs * TICKS_PER_MS });
            tl->put_MinSeekTime(TimeSpan{ startMs * TICKS_PER_MS });
            tl->put_MaxSeekTime(TimeSpan{ endMs * TICKS_PER_MS });
            tl->put_Position(TimeSpan{ clampedPos * TICKS_PER_MS });

            g_smtc2->UpdateTimelineProperties(tl);
            tl->Release();
        }
        raw->Release();
    }

    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_clear() {
    ensureLock();
    EnterCriticalSection(&g_lock);
    if (g_initialized) {
        if (g_updater) {
            g_updater->ClearAll();
            g_updater->Update();
        }
        if (g_smtc) {
            g_smtc->put_PlaybackStatus(MPS_Closed);
            g_smtc->put_IsEnabled(0);
        }
        g_lastThumbnailPath.clear();
    }
    LeaveCriticalSection(&g_lock);
}

SMTC_EXPORT void SMTC_CALL smtc_shutdown() {
    ensureLock();
    EnterCriticalSection(&g_lock);
    cleanupUnlocked();
    LeaveCriticalSection(&g_lock);
}
