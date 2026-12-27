"""Read-only Windows performance counters. No driver or administrator rights required."""
import ctypes
from datetime import datetime
import os
import sys


class PerformanceInfo(ctypes.Structure):
    # psapi.h PERFORMANCE_INFORMATION uses page counts and pointer-sized SIZE_T.
    _fields_ = [
        ("cb", ctypes.c_uint32),
        ("CommitTotal", ctypes.c_size_t),
        ("CommitLimit", ctypes.c_size_t),
        ("CommitPeak", ctypes.c_size_t),
        ("PhysicalTotal", ctypes.c_size_t),
        ("PhysicalAvailable", ctypes.c_size_t),
        ("SystemCache", ctypes.c_size_t),
        ("KernelTotal", ctypes.c_size_t),
        ("KernelPaged", ctypes.c_size_t),
        ("KernelNonpaged", ctypes.c_size_t),
        ("PageSize", ctypes.c_size_t),
        ("HandleCount", ctypes.c_uint32),
        ("ProcessCount", ctypes.c_uint32),
        ("ThreadCount", ctypes.c_uint32),
    ]


def snapshot(info, uptime_ms, version):
    page = info.PageSize
    if not page or not info.PhysicalTotal:
        raise ValueError("系统未返回有效的内存统计")
    return dict(
        local_time=datetime.now().isoformat(timespec="seconds"),
        version=".".join(map(str, version[:3])), uptime_s=uptime_ms // 1000,
        page_bytes=page, physical_bytes=info.PhysicalTotal * page,
        available_bytes=info.PhysicalAvailable * page, cache_bytes=info.SystemCache * page,
        commit_bytes=info.CommitTotal * page, limit_bytes=info.CommitLimit * page,
        peak_bytes=info.CommitPeak * page, kernel_bytes=info.KernelTotal * page,
        paged_bytes=info.KernelPaged * page, nonpaged_bytes=info.KernelNonpaged * page,
        handles=info.HandleCount, processes=info.ProcessCount, threads=info.ThreadCount,
    )


def read_stats():
    if os.name != "nt":
        raise ValueError("内核工具仅支持 Windows 接收端")
    api = ctypes.WinDLL("kernel32", use_last_error=True)
    performance = api.K32GetPerformanceInfo
    performance.argtypes = [ctypes.POINTER(PerformanceInfo), ctypes.c_uint32]
    performance.restype = ctypes.c_int
    ticks = api.GetTickCount64
    ticks.argtypes = []
    ticks.restype = ctypes.c_uint64
    info = PerformanceInfo(cb=ctypes.sizeof(PerformanceInfo))
    if not performance(ctypes.byref(info), info.cb):
        raise ctypes.WinError(ctypes.get_last_error())
    return snapshot(info, ticks(), sys.getwindowsversion().platform_version)


def kernel_stats(query, error):
    if set(query) - {"cmd", "id"}:
        raise error("内核工具只支持读取当前统计")
    try:
        return {"stats": read_stats()}
    except (OSError, ValueError, AttributeError) as exc:
        raise error(str(exc)) from exc
