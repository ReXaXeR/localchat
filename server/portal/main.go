package main

import (
	"embed"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

//go:embed site/index.html
var site embed.FS

var probe = &http.Client{Timeout: 450 * time.Millisecond, Transport: &http.Transport{}, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}

func responds(port int, path string) bool {
	resp, err := probe.Get(fmt.Sprintf("http://127.0.0.1:%d%s", port, path))
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 400 {
		return false
	}
	if path != "/" {
		var data struct{ Versions []string }
		return json.NewDecoder(io.LimitReader(resp.Body, 65536)).Decode(&data) == nil && len(data.Versions) > 0
	}
	return true
}

type service struct {
	Waiting   bool   `json:"waiting"`
	ID        string `json:"id"`
	Port      int    `json:"port"`
	Installed bool   `json:"installed"`
	Running   bool   `json:"running"`
}

func status(home, id, marker string, port int) service {
	_, err := os.Stat(filepath.Join(home, marker))
	installed := err == nil
	result := service{ID: id, Port: port, Installed: installed}
	if installed {
		result.Running = responds(port, "/") && (id != "chat" || responds(port, "/_matrix/client/versions"))
		if id == "kiwix" && !result.Running {
			files, e := os.ReadDir(filepath.Join(home, "storage/shared/Download/LocalChat/Zim"))
			result.Waiting = e == nil
			for _, f := range files {
				if !f.IsDir() && strings.HasSuffix(strings.ToLower(f.Name()), ".zim") {
					result.Waiting = false
					break
				}
			}
		}
	}
	return result
}

func main() {
	port := flag.Int("port", 8012, "portal HTTP port")
	home := flag.String("home", os.Getenv("HOME"), "Termux home directory")
	flag.Parse()
	if *home == "" {
		log.Fatal("HOME is empty")
	}
	http.HandleFunc("/api/services", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		json.NewEncoder(w).Encode([]service{
			status(*home, "chat", "localchat/localchat.sh", 8009),
			status(*home, "kiwix", "kiwix-server/kiwix.sh", 8010),
			status(*home, "skymap", "stellarium-web/stellarium.sh", 8011),
		})
	})
	http.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		content, _ := site.ReadFile("site/index.html")
		w.Write(content)
	})
	log.Printf("LocalChat portal listening on :%d", *port)
	log.Fatal(http.ListenAndServe(fmt.Sprintf(":%d", *port), nil))
}
