/* Read-only adapter for /api/alarms?action=current. No threshold recalculation. */
(function (root) {
    "use strict";
    const states = {
        NORMAL: ["判定正常", "normal"], ACTIVE_ALARM: ["存在活动报警", "danger"],
        STALE: ["数据陈旧", "warning"], NO_EFFECTIVE_RULE: ["无有效规则", "muted"],
        NO_DATA: ["暂无可判定采样", "muted"], PENDING: ["等待判定", "warning"],
        FAILED: ["判定失败", "danger"], NOT_EVALUATED: ["尚未判定", "warning"],
        UNBOUND: ["未绑定大棚", "warning"], INVALID_ASSOCIATION: ["归属无效", "warning"],
        NOT_SAMPLING_DEVICE: ["非采样设备", "muted"], NEEDS_NEW_SAMPLE: ["等待新样本", "warning"],
        OUT_OF_ORDER: ["乱序样本，未作当前判定", "warning"],
        UNAVAILABLE: ["状态未返回", "warning"]
    };
    const scope = "报警按大棚与指标汇总；关联事件可能由同棚另一设备触发，请核对事件中的触发设备。";
    function describe(code) {
        const pair = states[code] || ["未形成当前有效判定（" + String(code || "未知") + "）", "warning"];
        return {code, label: pair[0], tone: pair[1]};
    }
    function eventId(value) { return /^[1-9][0-9]{0,19}$/.test(String(value)) ? String(value) : null; }
    function eventHref(context, id) {
        const valid = eventId(id);
        return valid ? context + "/maintain/alarm/index.jsp?eventId=" + encodeURIComponent(valid) : null;
    }
    function key(d) { return String(d.device_pk) + ":" + d.metric_type; }
    function snapshot(data, bindings, houseId) {
        if (!data || String(data.greenhouse_id) !== String(houseId) || !Array.isArray(data.devices) || !Array.isArray(data.active_events)) {
            throw new Error("报警响应归属或格式不正确");
        }
        const current = bindings.filter(d => String(d.greenhouse_id) === String(houseId));
        const allowed = new Set(current.map(key)), seen = new Set();
        const devices = data.devices.filter(d => String(d.greenhouse_id) === String(houseId) && allowed.has(key(d)));
        devices.forEach(d => {
            if (seen.has(key(d))) throw new Error("报警设备响应重复，请重新核对归属");
            seen.add(key(d));
        });
        const byKey = new Map(devices.map(d => [key(d), d]));
        const events = new Map();
        function addEvent(e, metric) {
            if (!e || !eventId(e.id) || e.status === "closed" || !metric) return;
            if (e.greenhouse_id !== undefined && String(e.greenhouse_id) !== String(houseId)) return;
            events.set(String(e.id), {...e, metric_type: metric});
        }
        data.active_events.forEach(e => addEvent(e, e.metric_type));
        devices.forEach(d => addEvent(d.event, d.metric_type));
        return {phase: "ready", houseId, readAt: data.read_at || "", bindings: current, byKey, events: [...events.values()], received: devices.length};
    }
    function metric(view, code) {
        if (!view || view.phase !== "ready") {
            const failed = view && view.phase === "error";
            return {code: failed ? "READ_FAILED" : "LOADING", label: failed ? "报警状态读取失败" : "报警状态读取中", tone: failed ? "warning" : "muted", devices: [], events: [], message: failed ? view.message : "等待后台判定状态"};
        }
        const devices = view.bindings.filter(d => d.metric_type === code).map(d => {
            const record = view.byKey.get(key(d));
            const forbidden = d.sampling_allowed === false || d.device_type === "control";
            const status = describe(forbidden ? d.device_type === "control" ? "NOT_SAMPLING_DEVICE" : "INVALID_ASSOCIATION" : record ? record.current_state : "UNAVAILABLE");
            return {...status, binding: d, record, message: forbidden ? "当前档案/绑定不允许采样，不能沿用旧正常判定；历史事件保留" : record ? record.message || "" : "本轮未返回该绑定设备的状态，不能认定正常"};
        });
        const codes = [...new Set(devices.map(d => d.code))];
        const tones = devices.map(d => d.tone);
        const tone = tones.includes("danger") ? "danger" : tones.includes("warning") ? "warning" : tones.length && tones.every(t => t === "normal") ? "normal" : "muted";
        return {code: codes.length === 1 ? codes[0] : "MIXED", label: devices.length ? [...new Set(devices.map(d => d.label))].join("／") : "无当前绑定设备", tone, devices, events: view.events.filter(e => e.metric_type === code), message: scope};
    }
    function freshness(card) {
        if (!card || !card.has_data || !card.sample) return {label:"暂无当前采样", note:"历史记录可在采样页面查询。"};
        if (card.stale === true) return {label:"采样已陈旧", note:"仅保留历史读数；即使报警显示“判定正常”，也不能据此确认当前环境正常。"};
        if (card.stale === false) return {label:"采样在有效期内", note:"仅说明采样时间有效；是否越界请看报警判定，设备是否在线需另行核实。"};
        return {label:"采样时效未确认", note:"本轮未返回明确的时效标记，不能把读数当成实时状态。"};
    }
    const api = {snapshot, metric, describe, eventHref, scope, freshness};
    root.TwinAlarmView = api;
    if (typeof module !== "undefined" && module.exports) module.exports = api;
})(typeof window !== "undefined" ? window : globalThis);
