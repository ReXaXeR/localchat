package main

import (
 "net"
 "net/http"
 "net/http/httptest"
 "os"
 "path/filepath"
 "testing"
 "sync/atomic"
)
func TestServices(t *testing.T) {
 home:=t.TempDir()
 var up atomic.Bool
 srv:=httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter,r *http.Request) {
  if r.URL.Path=="/" { w.Write([]byte("chat"));return }
  if !up.Load(){http.Error(w,"backend down",502);return}
  w.Write([]byte(`{"versions":["v1.1"]}`))
 }))
 defer srv.Close()
 port:=srv.Listener.Addr().(*net.TCPAddr).Port
 if status(home,"chat","marker",port).Installed {t.Fatal("missing service")}
 if err:=os.WriteFile(filepath.Join(home,"marker"),[]byte("test"),0600);err!=nil{t.Fatal(err)}
 if status(home,"chat","marker",port).Running {t.Fatal("web alone is insufficient")}
 up.Store(true)
 if !status(home,"chat","marker",port).Running {t.Fatal("healthy chat")}
 srv.Close()
 if err:=os.MkdirAll(filepath.Join(home,"storage/shared/Download/LocalChat/Zim"),0700);err!=nil{t.Fatal(err)}
 if !status(home,"kiwix","marker",port).Waiting {t.Fatal("empty library")}
}
