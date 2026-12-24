package main

import (
	"archive/zip"
	"flag"
	"fmt"
	"io"
	"log"
	"mime"
	"net/http"
	"path"
	"strings"
)

func main() {
	archivePath := flag.String("archive", "", "SkyMap dist.zip")
	port := flag.Int("port", 8011, "HTTP port")
	flag.Parse()
	if *archivePath == "" { log.Fatal("missing -archive") }
	archive, err := zip.OpenReader(*archivePath)
	if err != nil { log.Fatal(err) }
	defer archive.Close()
	files := make(map[string]*zip.File, len(archive.File))
	for _, file := range archive.File {
		if !file.FileInfo().IsDir() { files[file.Name] = file }
	}
	if files["index.html"] == nil || len(files) < 100 { log.Fatal("SkyMap archive is incomplete") }
	http.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet && r.Method != http.MethodHead { http.Error(w, "method not allowed", http.StatusMethodNotAllowed); return }
		name := strings.TrimPrefix(path.Clean("/"+r.URL.Path), "/")
		if name == "" { name = "index.html" }
		file := files[name]
		if file == nil { http.NotFound(w, r); return }
		w.Header().Set("X-Content-Type-Options", "nosniff")
		contentType := mime.TypeByExtension(path.Ext(name))
		if contentType == "" { contentType = "application/octet-stream" }
		w.Header().Set("Content-Type", contentType)
		w.Header().Set("Content-Length", fmt.Sprint(file.UncompressedSize64))
		if r.Method == http.MethodHead { return }
		reader, err := file.Open()
		if err != nil { http.Error(w, "archive error", http.StatusInternalServerError); return }
		defer reader.Close()
		_, _ = io.Copy(w, reader)
	})
	log.Printf("SkyMap listening on :%d", *port)
	log.Fatal(http.ListenAndServe(fmt.Sprintf(":%d", *port), nil))
}
