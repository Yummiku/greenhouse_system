/* 集成驾驶舱：系统管理员专用，聚合已接通真实来源，未接通/失败/无数据分别显示。 */
(function () {
    "use strict";

    var REFRESH_MS = 30000;

    var startInput = document.getElementById("dash_start");
    var endInput = document.getElementById("dash_end");
    var refreshButton = document.getElementById("dash_refresh");
    var updatedText = document.getElementById("dash_updated");
    var rangeText = document.getElementById("dash_range");
    var statusText = document.getElementById("dash_status");
    var metricTimeText = document.getElementById("dash_metric_time");
    var loginTrendBox = document.getElementById("login_trend");
    var moduleChart = document.getElementById("module_chart");

    var timer = null;
    var loading = false;
    var applied = { startDate: "", endDate: "" };

    function pad(text) { return String(text).padStart(2, "0"); }

    function today() {
        var now = new Date();
        return now.getFullYear() + "-" + pad(now.getMonth() + 1) + "-" + pad(now.getDate());
    }

    function daysAgo(count) {
        var date = new Date();
        date.setDate(date.getDate() - count);
        return date.getFullYear() + "-" + pad(date.getMonth() + 1) + "-" + pad(date.getDate());
    }

    startInput.value = daysAgo(6);
    endInput.value = today();

    function escapeHtml(text) {
        return String(text == null ? "" : text)
                .replace(/&/g, "&amp;").replace(/</g, "&lt;")
                .replace(/>/g, "&gt;").replace(/"/g, "&quot;");
    }

    function clearState(box) {
        if (!box) return;
        box.classList.remove("is-empty", "is-alarm", "is-ok", "is-warn");
    }

    /**
     * 三类缺失分开：未接入（available=false）、读取失败（status=error）、无数据（查询成功但没有该字段）。
     * 有效返回 0 照常显示 0，不当作无数据。
     */
    function renderMetric(boxId, valueId, metric, pick, state) {
        var box = document.getElementById(boxId);
        var node = document.getElementById(valueId);
        if (!node) return;
        clearState(box);
        if (state) box.classList.add(state);

        if (!metric || !metric.status) {
            node.textContent = "—";
            return;
        }
        if (metric.status === "error") {
            node.textContent = "读取失败";
            clearState(box);
            box.classList.add("is-alarm");
            return;
        }
        if (metric.available === false) {
            node.textContent = "未接入";
            clearState(box);
            box.classList.add("is-empty");
            return;
        }
        var value = pick ? pick(metric) : metric.total;
        if (value == null) {
            node.textContent = "无数据";
            clearState(box);
            box.classList.add("is-empty");
            return;
        }
        node.textContent = value;
    }

    function metricTime(metric) {
        if (!metric || !metric.readAt) return "";
        var parts = String(metric.readAt).split(" ");
        return parts.length > 1 ? parts[1] : parts[0];
    }

    function renderMetricTimes(data) {
        var pieces = [
            ["采样", metricTime(data.sampling)],
            ["报警", metricTime(data.alarm)],
            ["待办", metricTime(data.todo)]
        ].filter(function (item) { return item[1]; })
                .map(function (item) { return item[0] + " " + item[1]; });
        metricTimeText.textContent = pieces.length ? "数据时间：" + pieces.join(" · ") : "";
    }

    function renderTrend(trend) {
        if (!trend || !trend.length) {
            loginTrendBox.innerHTML = "<p class=\"muted\">当前条件下暂无登录数据</p>";
            return;
        }
        var max = 1;
        trend.forEach(function (item) {
            max = Math.max(max, Number(item.success || 0) + Number(item.failure || 0));
        });
        loginTrendBox.innerHTML = trend.map(function (item) {
                    var successWidth = Math.round(Number(item.success || 0) * 100 / max);
                    var failureWidth = Math.round(Number(item.failure || 0) * 100 / max);
                    return "<div class=\"dash-bar-wrap\"><div class=\"dash-note\">" + escapeHtml(item.date)
                            + "　" + item.success + " / " + item.failure + "</div>"
                            + "<div class=\"dash-bar\"><span style=\"width:" + successWidth + "%\"></span></div>"
                            + "<div class=\"dash-bar fail\" style=\"margin-top:2px;\"><span style=\"width:" + failureWidth + "%\"></span></div></div>";
                }).join("");
    }

    function renderModules(byModule) {
        if (!byModule || !byModule.length) {
            moduleChart.innerHTML = "<p class=\"muted\">当前条件下暂无操作记录</p>";
            return;
        }
        var max = 1;
        byModule.forEach(function (item) { max = Math.max(max, Number(item.count || 0)); });
        moduleChart.innerHTML = byModule.map(function (item) {
                    var width = Math.round(Number(item.count || 0) * 100 / max);
                    return "<div class=\"dash-bar-wrap\"><div class=\"dash-note\">"
                            + escapeHtml(item.module || "未填写") + "　" + item.count + " 条</div>"
                            + "<div class=\"dash-bar\"><span style=\"width:" + width + "%\"></span></div></div>";
                }).join("");
    }

    async function load() {
        if (loading) return;
        loading = true;
        refreshButton.disabled = true;
        try {
            var result = await window.GHApi.get("/api/dashboard", {
                action: "integration",
                startDate: applied.startDate,
                endDate: applied.endDate
            });
            var data = result.data || {};
            var login = data.login || {};
            var operation = data.operation || {};
            var accounts = data.accounts || {};
            var messages = data.messageSystem || {};
            var greenhouse = data.greenhouse || {};
            var device = data.device || {};
            var sampling = data.sampling || {};
            var alarm = data.alarm || {};
            var todo = data.todo || {};

            setText("card_login_success", login.success);
            setText("card_login_failure", login.failure);
            setText("card_active_users", login.activeUsers);
            setText("card_op_total", operation.total);
            setText("card_account_total", accounts.total);
            setText("card_message_total", messages.total);

            renderMetric("card_gh_box", "card_gh_total", greenhouse, null, null);
            renderMetric("card_device_box", "card_device_total", device, null, null);
            renderMetric("card_sampling_box", "card_sampling_total", sampling, null, null);
            renderMetric("card_alarm_box", "card_alarm_active", alarm, function (m) { return m.active; }, "is-alarm");
            renderMetric("card_todo_box", "card_todo_total", todo, null, "is-warn");

            renderTrend(login.trend);
            renderModules(operation.byModule);
            renderMetricTimes(data);
            rangeText.textContent = applied.startDate + " ~ " + applied.endDate;
            updatedText.textContent = "上次成功：" + (data.updatedAt || "");
            statusText.textContent = "";
        } catch (error) {
            statusText.textContent = "读取失败：" + error.message
                    + (updatedText.textContent ? "（保留上次数据，" + updatedText.textContent + "）" : "");
        } finally {
            loading = false;
            refreshButton.disabled = false;
        }
    }

    function setText(id, value) {
        var node = document.getElementById(id);
        if (node) node.textContent = value == null ? "—" : value;
    }

    function applyAndLoad() {
        applied.startDate = startInput.value;
        applied.endDate = endInput.value;
        if (!applied.startDate || !applied.endDate) {
            statusText.textContent = "请选择起止日期后再刷新。";
            return;
        }
        load();
    }

    startInput.addEventListener("change", applyAndLoad);
    endInput.addEventListener("change", applyAndLoad);
    refreshButton.addEventListener("click", applyAndLoad);

    applied.startDate = startInput.value;
    applied.endDate = endInput.value;
    load();
    timer = window.setInterval(function () {
        if (document.hidden) return;
        load();
    }, REFRESH_MS);
    window.addEventListener("beforeunload", function () {
        if (timer) window.clearInterval(timer);
    });
})();
