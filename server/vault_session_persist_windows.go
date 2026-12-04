//go:build windows

package main

import (
	"errors"
	"fmt"
	"unsafe"

	"golang.org/x/sys/windows"
)

// vaultProtectKeyDPAPI 用 Windows DPAPI 包裹 32 字节保险箱主密钥(VMK)。
//
// CryptProtectData 默认把数据绑定到「当前 Windows 用户 + 本机」:同一用户在同一台
// 机器上才能解开,换用户 / 换机器都解不开。CRYPTPROTECT_UI_FORBIDDEN 保证后台服务
// 进程里不会弹出任何提示框。
func vaultProtectKeyDPAPI(vmk []byte) ([]byte, error) {
	if len(vmk) == 0 {
		return nil, errors.New("保险箱:待加密的密钥为空")
	}
	if uint64(len(vmk)) > uint64(^uint32(0)) {
		return nil, errors.New("保险箱:待加密的密钥过大")
	}
	in := windows.DataBlob{Size: uint32(len(vmk)), Data: &vmk[0]}
	var out windows.DataBlob
	if err := windows.CryptProtectData(&in, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &out); err != nil {
		return nil, fmt.Errorf("DPAPI CryptProtectData: %w", err)
	}
	if out.Data == nil || out.Size == 0 {
		return nil, errors.New("DPAPI CryptProtectData: 返回空数据")
	}
	// dataOut 的内存由 LocalAlloc 分配,必须先复制出来再 LocalFree。
	sealed := make([]byte, out.Size)
	copy(sealed, unsafe.Slice(out.Data, out.Size))
	_, _ = windows.LocalFree(windows.Handle(unsafe.Pointer(out.Data)))
	return sealed, nil
}

// vaultUnprotectKeyDPAPI 解开 CryptProtectData 的结果。
// 用户 / 机器不匹配(例如换人运行、拷贝到另一台机器)时返回错误,
// 上层把该会话当作「需要重新解锁」而不是让启动失败。
func vaultUnprotectKeyDPAPI(sealed []byte) ([]byte, error) {
	if len(sealed) == 0 {
		return nil, errors.New("保险箱:DPAPI 密文为空")
	}
	if uint64(len(sealed)) > uint64(^uint32(0)) {
		return nil, errors.New("保险箱:DPAPI 密文过大")
	}
	in := windows.DataBlob{Size: uint32(len(sealed)), Data: &sealed[0]}
	var out windows.DataBlob
	if err := windows.CryptUnprotectData(&in, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &out); err != nil {
		return nil, fmt.Errorf("DPAPI CryptUnprotectData: %w", err)
	}
	if out.Data == nil || out.Size == 0 {
		return nil, errors.New("DPAPI CryptUnprotectData: 返回空数据")
	}
	key := make([]byte, out.Size)
	copy(key, unsafe.Slice(out.Data, out.Size))
	_, _ = windows.LocalFree(windows.Handle(unsafe.Pointer(out.Data)))
	return key, nil
}
