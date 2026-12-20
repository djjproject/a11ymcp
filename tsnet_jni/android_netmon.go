//go:build android

package main

/*
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <string.h>

static int a11y_ifa_copy(const struct ifaddrs *ifa,
                         unsigned char *ip_out,
                         unsigned char *mask_out,
                         int *has_mask) {
    *has_mask = 0;
    if (!ifa || !ifa->ifa_addr) return 0;
    int fam = ifa->ifa_addr->sa_family;
    if (fam == AF_INET) {
        const struct sockaddr_in *sin = (const struct sockaddr_in *)ifa->ifa_addr;
        memcpy(ip_out, &sin->sin_addr, 4);
        if (ifa->ifa_netmask && ifa->ifa_netmask->sa_family == AF_INET) {
            const struct sockaddr_in *sm = (const struct sockaddr_in *)ifa->ifa_netmask;
            memcpy(mask_out, &sm->sin_addr, 4);
            *has_mask = 1;
        }
        return 4;
    }
    if (fam == AF_INET6) {
        const struct sockaddr_in6 *sin6 = (const struct sockaddr_in6 *)ifa->ifa_addr;
        memcpy(ip_out, &sin6->sin6_addr, 16);
        if (ifa->ifa_netmask && ifa->ifa_netmask->sa_family == AF_INET6) {
            const struct sockaddr_in6 *sm6 = (const struct sockaddr_in6 *)ifa->ifa_netmask;
            memcpy(mask_out, &sm6->sin6_addr, 16);
            *has_mask = 1;
        }
        return 16;
    }
    return 0;
}

static unsigned int a11y_if_index(const char *name) {
    if (!name) return 0;
    return if_nametoindex(name);
}
*/
import "C"

import (
	"net"
	"unsafe"

	"tailscale.com/net/netmon"
)

func init() {
	netmon.RegisterInterfaceGetter(androidSafeInterfaces)
}

func cFlagsToNetFlags(f C.uint) net.Flags {
	var out net.Flags
	if f&C.IFF_UP != 0 {
		out |= net.FlagUp
	}
	if f&C.IFF_BROADCAST != 0 {
		out |= net.FlagBroadcast
	}
	if f&C.IFF_LOOPBACK != 0 {
		out |= net.FlagLoopback
	}
	if f&C.IFF_POINTOPOINT != 0 {
		out |= net.FlagPointToPoint
	}
	if f&C.IFF_MULTICAST != 0 {
		out |= net.FlagMulticast
	}
	if f&C.IFF_RUNNING != 0 {
		out |= net.FlagRunning
	}
	return out
}

// androidSafeInterfaces enumerates network interfaces via bionic's getifaddrs(3)
// instead of Go's net.Interfaces() (syscall.NetlinkRIB(RTM_GETLINK)), which is
// blocked by SELinux on Android 11+ (API 30+) with "route ip+net: netlinkrib: permission denied".
func androidSafeInterfaces() ([]netmon.Interface, error) {
	var ifap *C.struct_ifaddrs
	if rc := C.getifaddrs(&ifap); rc != 0 || ifap == nil {
		// Never fail tsnet startup on restricted ROMs; return minimal loopback fallback.
		return []netmon.Interface{
			{
				Interface: &net.Interface{
					Index: 1,
					MTU:   65536,
					Name:  "lo",
					Flags: net.FlagUp | net.FlagLoopback | net.FlagRunning,
				},
				AltAddrs: []net.Addr{
					&net.IPNet{IP: net.IPv4(127, 0, 0, 1), Mask: net.CIDRMask(8, 32)},
				},
			},
		}, nil
	}
	defer C.freeifaddrs(ifap)

	byName := make(map[string]*netmon.Interface)
	order := make([]string, 0, 8)
	nextIdx := 1

	for cur := ifap; cur != nil; cur = cur.ifa_next {
		if cur.ifa_name == nil {
			continue
		}
		name := C.GoString(cur.ifa_name)
		if name == "" {
			continue
		}

		ni, ok := byName[name]
		if !ok {
			idx := int(C.a11y_if_index(cur.ifa_name))
			if idx <= 0 {
				idx = nextIdx
				nextIdx++
			}
			ni = &netmon.Interface{
				Interface: &net.Interface{
					Index: idx,
					MTU:   1500,
					Name:  name,
					Flags: cFlagsToNetFlags(cur.ifa_flags),
				},
				AltAddrs: make([]net.Addr, 0, 4), // non-nil prevents fallback to netlinkRIB
			}
			byName[name] = ni
			order = append(order, name)
		} else {
			ni.Flags |= cFlagsToNetFlags(cur.ifa_flags)
		}

		var ipBuf [16]C.uchar
		var maskBuf [16]C.uchar
		var hasMask C.int
		n := int(C.a11y_ifa_copy(
			cur,
			(*C.uchar)(unsafe.Pointer(&ipBuf[0])),
			(*C.uchar)(unsafe.Pointer(&maskBuf[0])),
			&hasMask,
		))
		if n == 4 {
			ip := make(net.IP, 4)
			for i := 0; i < 4; i++ {
				ip[i] = byte(ipBuf[i])
			}
			var mask net.IPMask
			if hasMask != 0 {
				mask = make(net.IPMask, 4)
				for i := 0; i < 4; i++ {
					mask[i] = byte(maskBuf[i])
				}
			} else {
				mask = net.CIDRMask(32, 32)
			}
			ni.AltAddrs = append(ni.AltAddrs, &net.IPNet{IP: ip, Mask: mask})
		} else if n == 16 {
			ip := make(net.IP, 16)
			for i := 0; i < 16; i++ {
				ip[i] = byte(ipBuf[i])
			}
			var mask net.IPMask
			if hasMask != 0 {
				mask = make(net.IPMask, 16)
				for i := 0; i < 16; i++ {
					mask[i] = byte(maskBuf[i])
				}
			} else {
				mask = net.CIDRMask(128, 128)
			}
			ni.AltAddrs = append(ni.AltAddrs, &net.IPNet{IP: ip, Mask: mask})
		}
	}

	res := make([]netmon.Interface, 0, len(order))
	for _, name := range order {
		res = append(res, *byName[name])
	}
	return res, nil
}
