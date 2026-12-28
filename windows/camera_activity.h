// Included by capture.cpp. Watch a Media Foundation symbolic link without
// activating any source. Only state changes leave this process.
#pragma once
#include <mferror.h>
#include <atomic>

#ifndef __IMFSensorActivityMonitor_INTERFACE_DEFINED__
// Older MinGW headers omit the sensor interfaces. Keep the mfidl.h vtable
// order through the last method we call. The factory is resolved at run time.
struct IMFSensorProcessActivity : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetProcessId(ULONG*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetStreamingState(BOOL*) = 0;
};
struct IMFSensorActivityReport : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetFriendlyName(LPWSTR, ULONG, ULONG*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetSymbolicLink(LPWSTR, ULONG, ULONG*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetProcessCount(ULONG*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetProcessActivity(ULONG, IMFSensorProcessActivity**) = 0;
};
struct IMFSensorActivitiesReport : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetCount(ULONG*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetActivityReport(ULONG, IMFSensorActivityReport**) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetActivityReportByDeviceName(LPCWSTR, IMFSensorActivityReport**) = 0;
};
struct IMFSensorActivitiesReportCallback : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE OnActivitiesReport(IMFSensorActivitiesReport*) = 0;
};
struct IMFSensorActivityMonitor : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE Start() = 0;
    virtual HRESULT STDMETHODCALLTYPE Stop() = 0;
};
#endif

namespace camera_activity {
static void emit(const char *event) {
    std::puts(event);
    std::fflush(stdout);
}

class Callback final : public IMFSensorActivitiesReportCallback {
    std::atomic<ULONG> refs{1};
    const std::wstring link;
public:
    explicit Callback(const std::wstring &value) : link(value) {}
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id, void **out) override {
        static const IID callbackId = {0xde5072ee,0xdbe3,0x46dc,{0x8a,0x87,0xb6,0xf6,0x31,0x19,0x47,0x51}};
        if (!out) return E_POINTER;
        *out = nullptr;
        if (id != IID_IUnknown && id != callbackId) return E_NOINTERFACE;
        *out = static_cast<IMFSensorActivitiesReportCallback*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG left = --refs;
        if (!left) delete this;
        return left;
    }

    HRESULT STDMETHODCALLTYPE OnActivitiesReport(IMFSensorActivitiesReport *reports) override {
        Com<IMFSensorActivityReport> report;
        HRESULT hr = reports->GetActivityReportByDeviceName(link.c_str(), report.put());
        // A callback about another device is not a stop event for this one.
        if (hr == MF_E_NOT_FOUND) return S_OK;
        if (FAILED(hr)) return hr;
        ULONG count = 0;
        if (FAILED(hr = report->GetProcessCount(&count))) return hr;
        for (ULONG i = 0; i < count; ++i) {
            Com<IMFSensorProcessActivity> process;
            BOOL streaming = FALSE;
            if (FAILED(hr = report->GetProcessActivity(i, process.put()))) return hr;
            if (FAILED(hr = process->GetStreamingState(&streaming))) return hr;
            if (streaming) {
                emit("active");
                return S_OK;
            }
        }
        emit("idle");
        return S_OK;
    }
};

static std::wstring attribute(IMFActivate *device, REFGUID key) {
    WCHAR *value = nullptr;
    UINT32 length = 0;
    if (FAILED(device->GetAllocatedString(key, &value, &length))) return {};
    std::wstring result(value, length);
    CoTaskMemFree(value);
    return result;
}

static void list() {
    Cameras cameras;
    std::printf("[");
    bool first = true;
    for (UINT32 i = 0; i < cameras.count; ++i) {
        auto link = attribute(cameras.devices[i], MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_SYMBOLIC_LINK);
        if (link.empty()) continue;
        auto name = attribute(cameras.devices[i], MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME);
        std::printf("%s{\"link\":%s,\"name\":%s}", first ? "" : ",", quoted(link.c_str()).c_str(),
                    quoted(name.c_str()).c_str());
        first = false;
    }
    std::printf("]\n");
}

// Monitoring runs without any window. The phone's heartbeat keeps it alive;
// a broken pipe or 45 seconds without a heartbeat ends it.
static bool heartbeat(HANDLE pipe, ULONGLONG &lastPulse) {
    DWORD available = 0;
    if (PeekNamedPipe(pipe, nullptr, 0, nullptr, &available, nullptr) == FALSE) return false;
    if (available) {
        char buffer[64];
        DWORD size = 0;
        if (!ReadFile(pipe, buffer, sizeof(buffer), &size, nullptr) || !size) return false;
        lastPulse = GetTickCount64();
    }
    return GetTickCount64() - lastPulse <= 45000;
}

static void watch(const char *peer, const char *shortId) {
    (void)peer;
    (void)shortId;
    char input[8192] = {};
    if (!std::fgets(input, sizeof(input), stdin) || !std::strchr(input, '\n')) throw E_INVALIDARG;
    input[std::strcspn(input, "\r\n")] = 0;
    wchar_t target[8192] = {};
    if (!MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, input, -1, target, 8192)) throw E_INVALIDARG;
    std::wstring link, name;
    {
        Cameras cameras;
        for (UINT32 i = 0; i < cameras.count; ++i) {
            auto key = attribute(cameras.devices[i], MF_DEVSOURCE_ATTRIBUTE_SOURCE_TYPE_VIDCAP_SYMBOLIC_LINK);
            if (key.empty() || _wcsicmp(key.c_str(), target)) continue;
            link = key;
            name = attribute(cameras.devices[i], MF_DEVSOURCE_ATTRIBUTE_FRIENDLY_NAME);
            break;
        }
    }
    (void)name;
    if (link.empty()) { emit("missing"); return; }
    HMODULE lib = LoadLibraryExW(L"mfsensorgroup.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
    using Factory = HRESULT (WINAPI *)(IMFSensorActivitiesReportCallback*, IMFSensorActivityMonitor**);
    auto create = lib ? reinterpret_cast<Factory>(GetProcAddress(lib, "MFCreateSensorActivityMonitor")) : nullptr;
    if (!create) { emit("unsupported"); return; }

    Com<IMFSensorActivitiesReportCallback> listener;
    *listener.put() = new Callback(link);
    Com<IMFSensorActivityMonitor> monitor;
    check(create(listener.get(), monitor.put()));
    check(monitor->Start());
    emit("ready");
    ULONGLONG lastPulse = GetTickCount64();
    HANDLE pipe = GetStdHandle(STD_INPUT_HANDLE);
    while (heartbeat(pipe, lastPulse)) Sleep(500);
    monitor->Stop();
    Com<IMFShutdown> shutdown;
    if (SUCCEEDED(monitor->QueryInterface(IID_IMFShutdown, reinterpret_cast<void**>(shutdown.put()))))
        shutdown->Shutdown();
    emit("stopped");
}
}  // namespace camera_activity
