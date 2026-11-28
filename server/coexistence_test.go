package main

import "testing"

// 这些断言是 docs/COEXISTENCE.md 的机器可执行版本:
// 任何人把端口 / 发现标识改回上游 LinNAS 的值,CI 会立刻失败。
func TestCoexistenceIdentityDoesNotCollideWithUpstream(t *testing.T) {
	const (
		upstreamPort        = 52700
		upstreamDiscovery   = 52701
		upstreamMagic       = "LINNAS_DISCOVER"
		upstreamMDNSType    = "_linnas._tcp."
		upstreamDataDirName = "linnas-data"
	)

	if DefaultPort == upstreamPort {
		t.Fatalf("DefaultPort 不得与上游 LinNAS 相同(%d)", upstreamPort)
	}
	if discoveryPort == upstreamDiscovery {
		t.Fatalf("discoveryPort 不得与上游 LinNAS 相同(%d)", upstreamDiscovery)
	}
	if DefaultPort == discoveryPort {
		t.Fatalf("HTTP 端口与发现端口不得相同(%d)", DefaultPort)
	}
	if discoveryMagic == upstreamMagic {
		t.Fatalf("discoveryMagic 不得与上游 LinNAS 相同(%q)", upstreamMagic)
	}
	if mdnsServiceType == upstreamMDNSType {
		t.Fatalf("mdnsServiceType 不得与上游 LinNAS 相同(%q)", upstreamMDNSType)
	}
	if dataDirName == upstreamDataDirName {
		t.Fatalf("dataDirName 不得与上游 LinNAS 相同(%q)", upstreamDataDirName)
	}
}

func TestIsDiscoveryProbe(t *testing.T) {
	cases := []struct {
		msg  string
		want bool
	}{
		{discoveryMagic, true},
		{discoveryMagic + ":1", true},
		{legacyDiscoveryMagic, true},
		{legacyDiscoveryMagic + ":1", true},
		{"  " + discoveryMagic + "  ", true}, // 调用方已 TrimSpace,这里只是兜底
		{"HELLO", false},
		{"", false},
	}
	for _, c := range cases {
		if got := isDiscoveryProbe(c.msg); got != c.want {
			t.Errorf("isDiscoveryProbe(%q) = %v, want %v", c.msg, got, c.want)
		}
	}
}
