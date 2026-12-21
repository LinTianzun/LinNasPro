package main

import (
	"strconv"
	"testing"
)

// 清晰度菜单与滤镜面板的档位归类:纯滤镜预设(preset-*)与用户烧录滤镜(filter-*)
// 都必须标记为 kind=filter,不能混进清晰度档位列表。
func TestPublicProfileKindSeparatesFilterPresets(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	out, def := reg.PublicFor("admin", "pc")
	if def != "original" {
		t.Fatalf("默认清晰度档应为 original, got %q", def)
	}
	kinds := make(map[string]string, len(out))
	for _, p := range out {
		kinds[p.ID] = p.Kind
	}
	for _, id := range []string{"preset-vivid", "preset-warm", "preset-vintage"} {
		if kinds[id] != "filter" {
			t.Errorf("%s 应为 filter, got %q", id, kinds[id])
		}
	}
	for _, id := range []string{"original", "720p", "480p", "enhance-1080p", "enhance-4k"} {
		if kinds[id] != "clarity" {
			t.Errorf("%s 应为 clarity, got %q", id, kinds[id])
		}
	}
	// 内置滤镜预设带 preset 标记,清晰度档不带;用户烧录的 filter-* 由 CreateWithOrigin 生成,
	// 同样不带 preset 标记(不能在客户端滤镜面板里重复出现)。
	for _, p := range out {
		switch p.ID {
		case "preset-vivid", "preset-warm", "preset-vintage", "preset-noir":
			if !p.Preset {
				t.Errorf("内置滤镜预设 %s 应带 preset 标记", p.ID)
			}
		case "original", "720p", "480p", "enhance-1080p", "enhance-4k":
			if p.Preset {
				t.Errorf("清晰度档 %s 不应带 preset 标记", p.ID)
			}
		}
	}
	userFilter := QualityProfile{
		ID: "filter-abc123", Label: "自定义滤镜", Enabled: true, UserUsable: true,
		Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
		Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
		Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}},
		SuperRes: SuperResSpec{Mode: SRModeOff},
	}
	if got := profileKind(&userFilter); got != "filter" {
		t.Fatalf("用户滤镜档应为 filter, got %q", got)
	}
	// 增强档带滤镜但有明确分辨率上限,仍属于清晰度档。
	enhance := QualityProfile{
		Clarity:  ClaritySpec{Mode: ClarityTranscode, MaxWidth: 1920, MaxHeight: 1080, VideoBps: 4000000, AudioBps: 192000, Container: "frag-mp4"},
		Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}},
		SuperRes: SuperResSpec{Mode: SRModeSharpen},
	}
	if got := profileKind(&enhance); got != "clarity" {
		t.Fatalf("增强档应为 clarity, got %q", got)
	}
}

// 档位满 64 个时,用户烧录滤镜应淘汰最旧的用户滤镜档,而不是直接失败或挤掉清晰度档。
func TestUserFilterCreationEvictsOldestFilterAtLimit(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	mkFilter := func(id string) QualityProfile {
		return QualityProfile{
			ID: id, Label: id, Enabled: true, UserUsable: true,
			Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
			Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
			Filters:  []FilterSpec{{Kind: FilterSharpen, Value: 0.5}},
			SuperRes: SuperResSpec{Mode: SRModeOff},
		}
	}
	seeds, _ := reg.List()
	for i := len(seeds); i < qualityMaxProfiles; i++ {
		if _, err := reg.CreateWithOrigin(mkFilter("filter-old-"+strconv.Itoa(i)), "user"); err != nil {
			t.Fatalf("填充第 %d 个档位失败: %v", i, err)
		}
	}
	created, err := reg.CreateWithOrigin(mkFilter("filter-new"), "user")
	if err != nil {
		t.Fatalf("满额后新增用户滤镜不应失败: %v", err)
	}
	list, _ := reg.List()
	if len(list) != qualityMaxProfiles {
		t.Fatalf("应保持 %d 个档位, got %d", qualityMaxProfiles, len(list))
	}
	if _, err := reg.Resolve(created.ID); err != nil {
		t.Fatalf("新用户滤镜应存在: %v", err)
	}
	pub, _ := reg.PublicFor("admin", "pc")
	for _, p := range pub {
		if p.ID == created.ID && p.Preset {
			t.Errorf("用户烧录滤镜档 %s 不应带 preset 标记(应只在预设列表里展示内置预设)", p.ID)
		}
	}
	// 种子清晰度档必须一个都不能少。
	for _, id := range []string{"original", "720p", "enhance-1080p", "preset-vivid"} {
		if _, err := reg.Resolve(id); err != nil {
			t.Errorf("内置档 %s 不应被淘汰: %v", id, err)
		}
	}
}

// 管理员把默认档误设成滤镜预设时,下发给客户端的默认清晰度仍回退 original。
func TestPublicForDefaultProfileIgnoresFilterPresets(t *testing.T) {
	reg := newProfileRegistry(t.TempDir())
	reg.mu.Lock()
	reg.settings.DefaultProfile = "preset-vivid"
	reg.mu.Unlock()
	_, def := reg.PublicFor("admin", "pc")
	if def != "original" {
		t.Fatalf("默认档指向滤镜预设时应回退 original, got %q", def)
	}
}