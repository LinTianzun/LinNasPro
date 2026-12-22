package main

import (
	"database/sql"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
)


func (s *Server) accountName(key string) string {
	key = strings.TrimSpace(key)
	switch {
	case key == "" || key == "guest":
		return "访客"
	case strings.HasPrefix(key, "id:"):
		if s.auth != nil {
			if u := s.auth.findByID(strings.TrimPrefix(key, "id:")); u != nil {
				if u.DisplayName != "" {
					return u.DisplayName
				}
				return u.Username
			}
		}
		return strings.TrimPrefix(key, "id:")
	case strings.HasPrefix(key, "name:"):
		return strings.TrimPrefix(key, "name:")
	}
	return key
}

// spaceMemberName 把成员键解析成展示名:账号成员走 accountName;设备成员显示
// 「账号名 · 设备名(别名优先)」。
func (s *Server) spaceMemberName(key string) string {
	acct, dev, isDev := spaceParseMember(key)
	if !isDev {
		return s.accountName(acct)
	}
	name := ""
	if s.devices != nil {
		name = s.devices.displayNameFor(dev)
	}
	if name == "" {
		name = dev
	}
	return s.accountName(acct) + " · " + name
}

func (s *Server) accountExists(key string) bool {
	if s.auth == nil {
		return false
	}
	if strings.HasPrefix(key, "id:") {
		return s.auth.findByID(strings.TrimPrefix(key, "id:")) != nil
	}
	if strings.HasPrefix(key, "name:") {
		return s.auth.findByName(strings.TrimPrefix(key, "name:")) != nil
	}
	return false
}

// ---- 实时推送(向会话全体成员广播) ----

func (s *Server) publishSpaceConvEvent(sp *spaceStore, convID, owner, typ string, seq int64) {
	if spaceIsSelfConv(convID, owner) {
		s.publishSpaceEvent(owner, typ, seq)
		return
	}
	members, err := sp.convMembers(spaceNormConvID(convID, owner))
	if err != nil || len(members) == 0 {
		s.publishSpaceEvent(owner, typ, seq)
		return
	}
	for _, m := range members {
		s.publishSpaceEvent(m, typ, seq)
	}
}

// ============================================================
//  HTTP handlers
// ============================================================

// handleSpaceConversations GET /api/space/conversations — 会话列表(含隐式 self)。
func (s *Server) handleSpaceConversations(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	list, err := sp.conversationSummaries(owner, spaceDeviceOf(r).ID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取会话列表失败: "+err.Error())
		return
	}
	for i := range list {
		for j := range list[i].Members {
			list[i].Members[j].Name = s.spaceMemberName(list[i].Members[j].Key)
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": list})
}

// handleSpaceCreateConversation POST /api/space/conversations {kind,members,title}
func (s *Server) handleSpaceCreateConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		Kind    string   `json:"kind"`
		Members []string `json:"members"`
		Title   string   `json:"title"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	if s.auth == nil || !s.auth.MultiUser() {
		writeErr(w, http.StatusBadRequest, errSpaceConvSingle.Error())
		return
	}
	kind := strings.TrimSpace(req.Kind)
	var others []string
	if kind == "device" {
		set := map[string]bool{}
		for _, m := range req.Members {
			m = strings.TrimSpace(m)
			if m == "" {
				continue
			}
			acct, did, isDev := spaceParseMember(m)
			if !isDev || acct != owner || did == "" {
				writeErr(w, http.StatusBadRequest, "设备会话成员必须是同一账号下的设备 (dev:<account>:<deviceID>)")
				return
			}
			if !sp.accountDeviceExists(owner, did) {
				writeErr(w, http.StatusBadRequest, "该设备尚未在使用对话空间")
				return
			}
			set[spaceDeviceMemberKey(owner, did)] = true
		}
		// 发起请求的设备自动成为成员。
		if dev := spaceDeviceOf(r); dev.ID != "" {
			set[spaceDeviceMemberKey(owner, dev.ID)] = true
		}
		for m := range set {
			others = append(others, m)
		}
		sort.Strings(others)
		if len(others) < 2 {
			writeErr(w, http.StatusBadRequest, errSpaceConvDevice.Error())
			return
		}
	} else {
		others = dedupeStrings(req.Members, owner)
		for _, m := range req.Members {
			m = strings.TrimSpace(m)
			if m == "" || m == owner {
				continue
			}
			if !s.accountExists(m) {
				writeErr(w, http.StatusBadRequest, errSpaceConvMember.Error())
				return
			}
		}
	}
	conv, err := sp.createConversation(owner, kind, strings.TrimSpace(req.Title), others)
	if err != nil {
		switch err {
		case errSpaceConvDirect, errSpaceConvGroup, errSpaceConvBadKind, errSpaceConvDevice:
			writeErr(w, http.StatusBadRequest, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "创建会话失败: "+err.Error())
		}
		return
	}
	for j := range conv.Members {
		conv.Members[j].Name = s.spaceMemberName(conv.Members[j].Key)
	}
	writeJSON(w, http.StatusOK, conv)
}

// handleSpaceUpdateConversation POST /api/space/conversations/update {id,title?,addMembers?,removeMembers?}
func (s *Server) handleSpaceUpdateConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID            string   `json:"id"`
		Title         *string  `json:"title"`
		AddMembers    []string `json:"addMembers"`
		RemoveMembers []string `json:"removeMembers"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	owner := spaceOwner(r)
	for _, m := range req.AddMembers {
		m = strings.TrimSpace(m)
		if m == "" || m == owner {
			continue
		}
		if spaceMemIsDevice(m) {
			acct, did, _ := spaceParseMember(m)
			if acct != owner || !sp.accountDeviceExists(owner, did) {
				writeErr(w, http.StatusBadRequest, "该设备尚未在使用对话空间")
				return
			}
			continue
		}
		if !s.accountExists(m) {
			writeErr(w, http.StatusBadRequest, errSpaceConvMember.Error())
			return
		}
	}
	conv, err := sp.updateConversation(owner, strings.TrimSpace(req.ID), req.Title, req.AddMembers, req.RemoveMembers)
	if err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		case errSpaceConvForbidden:
			writeErr(w, http.StatusForbidden, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "更新会话失败: "+err.Error())
		}
		return
	}
	for j := range conv.Members {
		conv.Members[j].Name = s.spaceMemberName(conv.Members[j].Key)
	}
	writeJSON(w, http.StatusOK, conv)
}

// handleSpaceLeaveConversation POST /api/space/conversations/leave {id}
func (s *Server) handleSpaceLeaveConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil || strings.TrimSpace(req.ID) == "" {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	deleted, err := sp.leaveConversation(spaceOwner(r), strings.TrimSpace(req.ID))
	if err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "退出会话失败: "+err.Error())
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": deleted})
}

// handleSpaceDeleteConversation DELETE /api/space/conversations?id=
func (s *Server) handleSpaceDeleteConversation(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少会话 id")
		return
	}
	if err := sp.deleteConversation(spaceOwner(r), id); err != nil {
		switch err {
		case errSpaceSelfConv:
			writeErr(w, http.StatusBadRequest, err.Error())
		case errSpaceConvNotFound:
			writeErr(w, http.StatusNotFound, err.Error())
		case errSpaceConvForbidden:
			writeErr(w, http.StatusForbidden, err.Error())
		default:
			writeErr(w, http.StatusInternalServerError, "删除会话失败: "+err.Error())
		}
		return
	}
	s.addAudit(r, auditActionSpaceDeleteConv, http.StatusOK, "conv="+id)
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

type spacePeerDevice struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Platform string `json:"platform"`
	LastSeen int64  `json:"lastSeen"`
	Online   bool   `json:"online"`
}

type spacePeerAccount struct {
	Key       string            `json:"key"`
	Name      string            `json:"name"`
	Self      bool              `json:"self"`
	AvatarUrl string            `json:"avatarUrl,omitempty"`
	Devices   []spacePeerDevice `json:"devices"`
}

// applyPeerAliases 用设备管理里的命名覆盖账号设备列表里的设备名。
// 取值口径与 applySpaceAliases 一致:别名 > 设备管理里记录的最新客户端名 > 原值;
// 取不到(设备从未访问过)时保留消息表里的原名,不做任何覆盖。
func (s *Server) applyPeerAliases(accounts []spacePeerAccount) {
	if s.devices == nil {
		return
	}
	cache := map[string]string{}
	online := map[string]bool{}
	for i := range accounts {
		for j := range accounts[i].Devices {
			did := accounts[i].Devices[j].ID
			if did == "" {
				continue
			}
			name, ok := cache[did]
			if !ok {
				name = s.devices.displayNameFor(did)
				cache[did] = name
			}
			if name != "" {
				accounts[i].Devices[j].Name = name
			}
			on, ok2 := online[did]
			if !ok2 {
				on = s.devices.onlineFor(did)
				online[did] = on
			}
			accounts[i].Devices[j].Online = on
		}
	}
}

// peerDevices 聚合 space_messages 里的设备信息(按 owner + device_id)。
func (st *spaceStore) peerDevices() (map[string][]spacePeerDevice, error) {
	rows, err := st.db.Query(`SELECT owner, device_id, device_name, platform, MAX(created) AS last
		FROM space_messages WHERE device_id <> '' GROUP BY owner, device_id ORDER BY last DESC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := map[string][]spacePeerDevice{}
	for rows.Next() {
		var owner string
		var d spacePeerDevice
		if err := rows.Scan(&owner, &d.ID, &d.Name, &d.Platform, &d.LastSeen); err != nil {
			return nil, err
		}
		out[owner] = append(out[owner], d)
	}
	return out, rows.Err()
}

// handleSpacePeers GET /api/space/peers — 可发起会话的账号与设备候选。
func (s *Server) handleSpacePeers(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	owner := spaceOwner(r)
	devs, err := sp.peerDevices()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取账号设备失败: "+err.Error())
		return
	}
	out := make([]spacePeerAccount, 0)
	seen := map[string]bool{}
	if s.auth != nil {
		for _, u := range s.auth.List() {
			id := asString(u["id"])
			if id == "" {
				continue
			}
			key := "id:" + id
			name := asString(u["username"])
			if dn := asString(u["displayName"]); dn != "" {
				name = dn
			}
			out = append(out, spacePeerAccount{Key: key, Name: name, Self: key == owner, AvatarUrl: asString(u["avatarUrl"]), Devices: devs[key]})
			seen[key] = true
		}
	}
	for key, ds := range devs {
		if seen[key] {
			continue
		}
		out = append(out, spacePeerAccount{Key: key, Name: s.accountName(key), Self: key == owner, Devices: ds})
		seen[key] = true
	}
	if !seen[owner] {
		out = append(out, spacePeerAccount{Key: owner, Name: s.accountName(owner), Self: true, Devices: devs[owner]})
	}
	// 确保当前设备出现在自己的设备列表里(即使它还没发过消息),带 deviceID/名称/平台,
	// 供前端发起「同账号设备↔设备」会话时选择。
	if cur := spaceDeviceOf(r); cur.ID != "" {
		for i := range out {
			if !out[i].Self {
				continue
			}
			found := false
			for _, d := range out[i].Devices {
				if d.ID == cur.ID {
					found = true
					break
				}
			}
			if !found {
				name := cur.Name
				if s.devices != nil {
					if nm := s.devices.displayNameFor(cur.ID); nm != "" {
						name = nm
					}
				}
				out[i].Devices = append([]spacePeerDevice{{
					ID: cur.ID, Name: name, Platform: cur.Platform, LastSeen: time.Now().Unix(), Online: true,
				}}, out[i].Devices...)
			}
		}
	}
	for i := range out {
		if out[i].Devices == nil {
			out[i].Devices = []spacePeerDevice{}
		}
	}
	// 设备管理里登记过、但还没在对话里发过消息的设备,也补进「我的设备」候选;
	// 按设备 ID 去重,平台 / 在线状态以设备管理记录为准。
	if s.devices != nil {
		for i := range out {
			if !out[i].Self {
				continue
			}
			have := map[string]bool{}
			for _, d := range out[i].Devices {
				have[d.ID] = true
			}
			for _, rd := range s.devices.peersDevices() {
				if !have[rd.ID] {
					out[i].Devices = append(out[i].Devices, rd)
					have[rd.ID] = true
				}
			}
		}
	}
	// 设备管理里改过名(别名)后,「新建会话」里列出的设备也要显示别名 ——
	// 否则前端拿到的还是消息里记录的旧名称(甚至 UA 派生的默认名)。
	// 与 applySpaceAliases 同源:别名 > 客户端上报名 > 原值。
	s.applyPeerAliases(out)
	sort.SliceStable(out, func(i, j int) bool {
		if out[i].Self != out[j].Self {
			return out[i].Self
		}
		return out[i].Name < out[j].Name
	})
	writeJSON(w, http.StatusOK, map[string]any{"accounts": out})
}

// handleSpaceDownloads GET /api/space/downloads?limit= — 管理员看全部,普通仅自己。
func (s *Server) handleSpaceDownloads(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	limit := 50
	if v, err := strconv.Atoi(r.URL.Query().Get("limit")); err == nil && v > 0 {
		limit = v
	}
	if limit > 500 {
		limit = 500
	}
	owner := spaceOwner(r)
	u := userFrom(r)
	admin := u != nil && u.Role == "admin"
	var rows *sql.Rows
	var err error
	if admin {
		rows, err = sp.db.Query(`SELECT id, attachment, account, ip, ua, at FROM space_downloads
			ORDER BY at DESC, id DESC LIMIT ?`, limit)
	} else {
		rows, err = sp.db.Query(`SELECT id, attachment, account, ip, ua, at FROM space_downloads
			WHERE account = ? ORDER BY at DESC, id DESC LIMIT ?`, owner, limit)
	}
	if err != nil {
		writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
		return
	}
	defer rows.Close()
	items := make([]spaceDownloadRecord, 0, limit)
	for rows.Next() {
		var rec spaceDownloadRecord
		if err := rows.Scan(&rec.ID, &rec.Attachment, &rec.Account, &rec.IP, &rec.UA, &rec.At); err != nil {
			writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
			return
		}
		items = append(items, rec)
	}
	if err := rows.Err(); err != nil {
		writeErr(w, http.StatusInternalServerError, "读取下载记录失败: "+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items})
}

func asString(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	return ""
}
