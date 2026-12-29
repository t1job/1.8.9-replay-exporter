# To be sourced. "slot" waits until another client may start: at most 3 at once, and a second or third one only while
# other programs leave at least 5 GB of memory free. So the tests do not slow down whatever else the computer is doing.
room(){ python -c "
import ctypes
class M(ctypes.Structure): _fields_ = [('n', ctypes.c_ulong), ('l', ctypes.c_ulong)] + [(x, ctypes.c_ulonglong) for x in 'abcdefg']
m = M(); m.n = ctypes.sizeof(m); ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(m)); print(int(m.b > 5 * 2 ** 30))"; }
slot(){ local n; while true; do n=$(jobs -rp | wc -l); { [ "$n" = 0 ] || { [ "$n" -lt 3 ] && [ "$(room)" = 1 ]; }; } && break; sleep 1; done; }
