package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestSaveConfigAtomic(t *testing.T) {
	dir := t.TempDir()
	cfg := &Config{DataDir: dir, Port: 52700, Token: "secret-token"}
	if err := cfg.SaveConfig(); err != nil {
		t.Fatalf("SaveConfig() error = %v", err)
	}
	path := filepath.Join(dir, configFileName)
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read config: %v", err)
	}
	var got Config
	if err := json.Unmarshal(raw, &got); err != nil {
		t.Fatalf("config is not valid JSON: %v", err)
	}
	if got.Port != 52700 || got.Token != "secret-token" {
		t.Fatalf("unexpected config: port=%d token=%q", got.Port, got.Token)
	}
	if _, err := os.Stat(path + ".tmp"); !os.IsNotExist(err) {
		t.Fatalf("temporary config file was not cleaned up: %v", err)
	}
}
