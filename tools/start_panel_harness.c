/* Exercise the panel's native token/stop helpers without opening UAC or a GUI. */
#define _WIN32_WINNT 0x0601
#define _CRT_RAND_S
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <shellapi.h>
#include <stdlib.h>
#include <wchar.h>

static int shell_succeeds = 0, shell_calls = 0, destroyed = 0;
static wchar_t requested_verb[32], requested_args[2048];
static BOOL WINAPI fake_shell(SHELLEXECUTEINFOW *info)
{
    ++shell_calls;
    wcsncpy(requested_verb, info->lpVerb, 31);
    wcsncpy(requested_args, info->lpParameters, 2047);
    info->hProcess = NULL;
    if (!shell_succeeds) SetLastError(ERROR_CANCELLED);
    return shell_succeeds;
}
static int WINAPI fake_message(HWND hwnd, LPCWSTR text, LPCWSTR title, UINT type)
{
    (void)hwnd; (void)text; (void)title; (void)type;
    return IDOK;
}
static BOOL WINAPI fake_destroy(HWND hwnd)
{
    (void)hwnd;
    ++destroyed;
    return TRUE;
}
#define ID_TEST_OFFER 9001
/* Capture the pairing label exactly as it would appear in the local panel. */
static wchar_t offer_text[128];
static BOOL WINAPI capture_label(HWND hwnd, LPCWSTR text)
{
    if (hwnd == (HWND)(UINT_PTR)ID_TEST_OFFER) {
        wcsncpy(offer_text, text, 127);
        offer_text[127] = 0;
    }
    return TRUE;
}
#define SetWindowTextW capture_label
#define ShellExecuteExW fake_shell
#define MessageBoxW fake_message
#define DestroyWindow fake_destroy
#define wWinMain panel_unused_entry
#include "../windows/start_panel.c"
#undef SetWindowTextW
#undef ShellExecuteExW
#undef MessageBoxW
#undef DestroyWindow

__declspec(dllexport) int panel_elevated(int pid) { return process_elevated(pid); }
__declspec(dllexport) int panel_running(void) { return running_pid(); }
__declspec(dllexport) void panel_tail(wchar_t *out) { panel_log_tail(out, 1600); }
__declspec(dllexport) int panel_stop(int pid) { return stop_receiver_process(pid); }
__declspec(dllexport) int panel_appdata(const wchar_t *path) { return _wputenv_s(L"APPDATA", path); }
__declspec(dllexport) int panel_request_admin(int approve)
{
    shell_succeeds = approve; shell_calls = 0; destroyed = 0;
    requested_verb[0] = 0; requested_args[0] = 0;
    int result = open_admin_panel(NULL);
    int argc = 0;
    wchar_t **argv = CommandLineToArgvW(requested_args, &argc);
    int valid = argv && argc == 3 && wcscmp(argv[0], L"--restart-admin") == 0 &&
        wcscmp(argv[1], L"--profile-appdata") == 0 && wcscmp(argv[2], _wgetenv(L"APPDATA")) == 0;
    if (argv) LocalFree(argv);
    return result == approve && shell_calls == 1 && destroyed == approve && valid && wcscmp(requested_verb, L"runas") == 0;
}

__declspec(dllexport) int panel_offer(int pid) { return new_offer(pid); }
__declspec(dllexport) void panel_cancel_offer(void) { cancel_offer(); }
__declspec(dllexport) const wchar_t *panel_offer_label(int pid)
{
    offer_text[0] = 0;
    g_offer = (HWND)(UINT_PTR)ID_TEST_OFFER;
    refresh_offer(pid);
    g_offer = NULL;
    return offer_text;
}
