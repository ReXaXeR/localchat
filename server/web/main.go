package main

import (
	"embed"
	"flag"
	"fmt"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"strings"
)

//go:embed dist/*
var assets embed.FS

func localIP() net.IP {
	// Android can deny netlink access. A UDP route lookup sends no packet.
	conn, err := net.Dial("udp4", "192.0.2.1:9")
	if err != nil {
		return nil
	}
	defer conn.Close()
	if address, ok := conn.LocalAddr().(*net.UDPAddr); ok {
		return address.IP.To4()
	}
	return nil
}

func main() {
	port := flag.Int("port", 8009, "local browser chat port")
	backend := flag.String("backend", "http://127.0.0.1:8008", "local Matrix API")
	printIP := flag.Bool("print-ip", false, "print route-selected local IPv4 address")
	flag.Parse()
	if *printIP {
		if ip := localIP(); ip != nil {
			fmt.Println(ip)
		}
		return
	}
	root, err := fs.Sub(assets, "dist")
	if err != nil {
		log.Fatal(err)
	}
	static := http.FileServer(http.FS(root))
	backendURL, err := url.Parse(*backend)
	if err != nil {
		log.Fatal(err)
	}
	proxy := httputil.NewSingleHostReverseProxy(backendURL)
	proxy.ErrorHandler = func(w http.ResponseWriter, r *http.Request, err error) {
		http.Error(w, "Matrix server is not running", http.StatusBadGateway)
	}
	app := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Content-Security-Policy", "default-src 'self' blob: data:; script-src 'self'; style-src 'self'; font-src 'self'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'")
		if strings.HasPrefix(r.URL.Path, "/_matrix/") {
			proxy.ServeHTTP(w, r)
			return
		}
		if r.URL.Path == "/" {
			w.Header().Set("Cache-Control", "no-store")
		}
		static.ServeHTTP(w, r)
	})
	address := fmt.Sprintf(":%d", *port)
	log.Printf("browser chat: http://0.0.0.0:%d", *port)
	log.Fatal(http.ListenAndServe(address, app))
}
