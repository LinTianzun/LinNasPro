package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
)

func TestProbeCollectionsJSON(t *testing.T) {
	dir := t.TempDir()
	src, err := os.ReadFile(filepath.Join("..", "release", "linnas-data", "collections.json"))
	if err != nil {
		t.Skip(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "collections.json"), src, 0o644); err != nil {
		t.Fatal(err)
	}
	cs := newCollectionStore(dir)
	items := cs.list("id:u1")
	b, _ := json.Marshal(map[string]any{"items": items})
	var m map[string]any
	_ = json.Unmarshal(b, &m)
	arr := m["items"].([]any)
	for _, it := range arr {
		c := it.(map[string]any)
		e, _ := c["entries"].([]any)
		name, _ := c["name"].(string)
		t.Logf("%s entries=%d name=%v", c["id"], len(e), name)
	}
}
