package main

import (
	"flag"
	"fmt"
	"net"
	"os"
	"os/signal"
	"strings"
	"syscall"

	"github.com/grandcat/zeroconf"
)

func main() {
	name := flag.String("name", "", "persistent Matrix server name")
	port := flag.Int("port", 8008, "Matrix HTTP port")
	flag.Parse()
	if *name == "" || !strings.HasSuffix(*name, ".local") || *port < 1 || *port > 65535 {
		fmt.Fprintln(os.Stderr, "invalid server name or port")
		os.Exit(2)
	}
	var ips []string
	interfaces, err := net.Interfaces()
	if err != nil {
		panic(err)
	}
	for _, iface := range interfaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addresses, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, address := range addresses {
			ip, _, err := net.ParseCIDR(address.String())
			if err == nil && ip.To4() != nil {
				ips = append(ips, ip.String())
			}
		}
	}
	if len(ips) == 0 {
		fmt.Fprintln(os.Stderr, "no active IPv4 network interface")
		os.Exit(1)
	}
	server, err := zeroconf.RegisterProxy("LocalChat", "_localchat._tcp", "local.", *port, *name, ips, []string{"server_name=" + *name}, nil)
	if err != nil {
		panic(err)
	}
	defer server.Shutdown()
	sig := make(chan os.Signal, 1)
	signal.Notify(sig, syscall.SIGINT, syscall.SIGTERM)
	<-sig
}
