(function () {
    "use strict";

    var saveButton = document.getElementById("message_save_draft");
    var formStatus = document.getElementById("message_form_status");
    var titleInput = document.getElementById("message_title");
    var typeSelect = document.getElementById("message_type");
    var recipientSelect = document.getElementById("message_recipient");
    var contentInput = document.getElementById("message_content");
    var refreshButton = document.getElementById("message_outbox_refresh");
    var outboxStatus = document.getElementById("message_outbox_status");
    var outboxBody = document.getElementById("message_outbox_body");
    var statusSelect = document.getElementById("outbox_status");
    var sortSelect = document.getElementById("outbox_sort");
    var dirSelect = document.getElementById("outbox_dir");
    var pageSizeSelect = document.getElementById("outbox_size");
    var pageInfo = document.getElementById("message_outbox_page_info");
    var prevButton = document.getElementById("message_outbox_prev");
    var nextButton = document.getElementById("message_outbox_next");
    var exportButton = document.getElementById("message_outbox_export");
    var printButton = document.getElementById("message_outbox_print");
    var newDraftButton = document.getElementById("message_new_draft");
    var modalTitle = document.getElementById("message_modal_title");
    var searchButton = document.getElementById("outbox_search");
    var resetButton = document.getElementById("outbox_reset");
    var statTotal = document.getElementById("outbox_stat_total");
    var statDraft = document.getElementById("outbox_stat_draft");
    var statSent = document.getElementById("outbox_stat_sent");
    var statWithdrawn = document.getElementById("outbox_stat_withdrawn");
    var typeChart = document.getElementById("outbox_type_chart");

    // 角色3页面上不渲染表单，直接结束。
    if (!saveButton || !outboxBody) return;

    var currentPage = 1;
    var currentPages = 0;
    var loading = false;
    var lastRows = [];
    var lastTotal = 0;
    /** 0 表示新建；大于 0 表示正在编辑的草稿编号。 */
    var editingId = 0;
    var recipientLoaded = false;
    var recipientLoading = false;
    var TYPE_LABELS = { notice: "通知", task: "任务", system: "系统" };

    function showFailure(target, message) {
        target.textContent = message;
        window.alert(message);
    }

    function typeLabel(type) {
        return TYPE_LABELS[type] || type || "未分类";
    }

    function emptyRow(text) {
        var row = document.createElement("tr");
        var cell = document.createElement("td");
        cell.colSpan = 7;
        cell.className = "text-center";
        cell.textContent = text;
        row.appendChild(cell);
        return row;
    }

    function cell(text) {
        var td = document.createElement("td");
        td.textContent = text;
        return td;
    }

    async function sendDraft(id, button) {
        button.disabled = true;
        try {
            await window.GHApi.post("/api/messages", { action: "sendDraft", id: id });
            outboxStatus.textContent = "消息 " + id + " 已发送。";
            await loadOutbox();
        } catch (error) {
            button.disabled = false;
            showFailure(outboxStatus, "发送失败：" + (error.message || "请稍后重试。"));
        }
    }

    function statusLabel(status) {
        if (status === "draft") return "草稿";
        if (status === "withdrawn") return "已撤回";
        return "已发送";
    }

    async function withdrawMessage(id, button) {
        if (!window.confirm("确认撤回这条消息？撤回后接收人看不到它。")) {
            return;
        }
        button.disabled = true;
        try {
            await window.GHApi.post("/api/messages", { action: "withdraw", id: id });
            outboxStatus.textContent = "消息已撤回。";
            await loadOutbox();
        } catch (error) {
            button.disabled = false;
            showFailure(outboxStatus, "撤回失败：" + (error.message || "请稍后重试。"));
        }
    }

    async function deleteDraft(id, button) {
        if (!window.confirm("确认删除这条草稿？")) {
            return;
        }
        button.disabled = true;
        try {
            await window.GHApi.post("/api/messages", { action: "deleteDraft", id: id });
            outboxStatus.textContent = "草稿已删除。";
            await loadOutbox();
        } catch (error) {
            button.disabled = false;
            showFailure(outboxStatus, "删除失败：" + (error.message || "请稍后重试。"));
        }
    }

    /**
     * 拉取启用账号作为接收人选项。接口返回 id + display_name，
     * 提交时仍只传 id；停用账号不会出现在新建列表里。
     */
    async function loadRecipients() {
        if (recipientLoaded || recipientLoading || !recipientSelect) return;
        recipientLoading = true;
        var previousValue = recipientSelect.value;
        recipientSelect.disabled = true;
        try {
            if (!window.GHApi) {
                throw new Error("公共请求工具未加载，请检查脚本引用顺序");
            }
            var result = await window.GHApi.get("/api/users", { action: "options" });
            var items = (result.data && result.data.items) || [];
            recipientSelect.innerHTML = "";
            recipientSelect.add(new Option("请选择接收人", ""));
            items.forEach(function (user) {
                var id = String(user.id);
                var name = user.display_name || ("账号 " + id);
                recipientSelect.add(new Option(name + "（ID " + id + "）", id));
            });
            recipientLoaded = true;
            if (previousValue) {
                ensureRecipientOption(previousValue, "ID " + previousValue);
                recipientSelect.value = previousValue;
            }
        } catch (error) {
            showFailure(formStatus, "接收人列表加载失败：" + (error.message || "请稍后重试。"));
        } finally {
            recipientLoading = false;
            recipientSelect.disabled = false;
        }
    }

    /** 编辑旧草稿时，原接收人可能已停用，保留一个可见选项避免下拉变空。 */
    function ensureRecipientOption(id, label) {
        if (!recipientSelect || !id) return;
        var value = String(id);
        for (var i = 0; i < recipientSelect.options.length; i++) {
            if (recipientSelect.options[i].value === value) return;
        }
        recipientSelect.add(new Option(label, value));
    }

    /** 打开编辑弹窗：只有草稿行会调用，发送后的消息不提供编辑入口。 */
    async function openEditor(message) {
        editingId = message.id;
        await loadRecipients();
        titleInput.value = message.title || "";
        typeSelect.value = message.messageType || "notice";
        if (message.recipientId == null) {
            recipientSelect.value = "";
        } else {
            ensureRecipientOption(message.recipientId,
                    "ID " + message.recipientId + (recipientLoaded ? "（已停用）" : ""));
            recipientSelect.value = String(message.recipientId);
        }
        contentInput.value = message.content || "";
        formStatus.textContent = "";
        if (modalTitle) {
            modalTitle.textContent = "编辑草稿 #" + message.id;
        }
        saveButton.textContent = "保存修改";
        if (window.jQuery) {
            window.jQuery("#message_form_modal").modal("show");
        }
        titleInput.focus();
    }

    function smallButton(label, cssClass, handler) {
        var button = document.createElement("button");
        button.type = "button";
        button.className = "btn btn-xs " + cssClass;
        button.style.marginRight = "4px";
        button.textContent = label;
        button.addEventListener("click", handler);
        return button;
    }

    function buildRow(message) {
        var row = document.createElement("tr");
        row.appendChild(cell(message.id));
        row.appendChild(cell(message.title));
        row.appendChild(cell(typeLabel(message.messageType)));
        row.appendChild(cell(message.recipientId));
        row.appendChild(cell(message.sendStatus === "draft" ? "草稿"
                : (message.sendStatus === "withdrawn" ? "已撤回" : "已发送")));
        row.appendChild(cell(message.sentAt || "未发送"));

        // 操作列禁用换行，三个按钮保持同一排，行高不会被撑高。
        var actionCell = document.createElement("td");
        actionCell.style.whiteSpace = "nowrap";
        if (message.sendStatus === "draft") {
            actionCell.appendChild(smallButton("编辑", "default", function () {
                openEditor(message);
            }));
            actionCell.appendChild(smallButton("发送", "green", function (event) {
                sendDraft(message.id, event.currentTarget);
            }));
            actionCell.appendChild(smallButton("删除", "red", function (event) {
                deleteDraft(message.id, event.currentTarget);
            }));
        } else if (message.sendStatus === "sent") {
            actionCell.appendChild(smallButton("撤回", "yellow-crusta", function (event) {
                withdrawMessage(message.id, event.currentTarget);
            }));
        } else {
            actionCell.textContent = "—";
        }
        row.appendChild(actionCell);
        return row;
    }

    function renderPager(data) {
        if (!pageInfo) return;
        var total = Number(data.total || 0);
        var page = Number(data.page || 1);
        var pages = Number(data.pages || 0);
        currentPage = page;
        currentPages = pages;
        pageInfo.textContent = total === 0
                ? "共 0 条"
                : "第 " + page + " / " + Math.max(pages, 1) + " 页，共 " + total + " 条";
        if (prevButton) prevButton.disabled = loading || page <= 1;
        if (nextButton) nextButton.disabled = loading || page >= pages;
    }

    async function loadOutboxStats() {
        if (!statTotal || !window.GHApi) return;
        try {
            var result = await window.GHApi.get("/api/messages", {
                action: "statsOutbox",
                sendStatus: "",
                sortBy: "createdAt",
                sortDir: "desc"
            });
            var data = result.data || {};
            statTotal.textContent = data.total == null ? "—" : data.total;
            statDraft.textContent = data.draft == null ? "—" : data.draft;
            statSent.textContent = data.sent == null ? "—" : data.sent;
            statWithdrawn.textContent = data.withdrawn == null ? "—" : data.withdrawn;

            if (!typeChart) return;
            var byType = data.byType || [];
            if (!byType.length) {
                typeChart.innerHTML = "<p class=\"muted\">当前条件下暂无数据</p>";
                return;
            }
            var max = 1;
            byType.forEach(function (item) {
                max = Math.max(max, Number(item.count || 0));
            });
            typeChart.innerHTML = byType.map(function (item) {
                var width = Math.round(Number(item.count || 0) * 100 / max);
                return "<div class=\"log-bar-wrap\">"
                        + "<div class=\"muted\">" + typeLabel(item.type)
                        + "　" + item.count + " 条</div>"
                        + "<div class=\"log-bar\"><span style=\"width:" + width + "%\"></span></div>"
                        + "</div>";
            }).join("");
        } catch (error) {
            if (typeChart) {
                typeChart.innerHTML = "<p class=\"muted\">统计加载失败："
                        + (error.status === 403 ? "您没有权限查看发件记录" : error.message) + "</p>";
            }
        }
    }

    async function loadOutbox() {
        if (loading) return;
        loading = true;
        refreshButton.disabled = true;
        outboxStatus.textContent = "正在加载发件记录……";
        outboxBody.textContent = "";

        try {
            if (!window.GHApi) {
                throw new Error("公共请求工具未加载，请检查脚本引用顺序");
            }
            var result = await window.GHApi.get("/api/messages", {
                action: "listOutbox",
                sendStatus: statusSelect ? statusSelect.value : "",
                sortBy: sortSelect ? sortSelect.value : "createdAt",
                sortDir: dirSelect ? dirSelect.value : "desc",
                page: currentPage,
                pageSize: pageSizeSelect ? pageSizeSelect.value : 10
            });
            var data = result.data || {};
            var list = data.list || [];
            lastRows = list;
            lastTotal = Number(data.total || 0);

            if (list.length === 0) {
                outboxBody.appendChild(emptyRow("当前条件下没有发件记录。"));
                outboxStatus.textContent = "共 0 条发件记录。";
            } else {
                var drafts = 0;
                list.forEach(function (message) {
                    if (message.sendStatus === "draft") drafts++;
                    outboxBody.appendChild(buildRow(message));
                });
                outboxStatus.textContent = "本页 " + list.length + " 条，其中草稿 " + drafts + " 条。";
            }
            renderPager(data);
        } catch (error) {
            outboxBody.appendChild(emptyRow("加载失败。"));
            outboxStatus.textContent = error.status === 403
                    ? "您没有权限查看发件记录。"
                    : "加载失败：" + error.message;
            if (pageInfo) pageInfo.textContent = "—";
        } finally {
            loading = false;
            refreshButton.disabled = false;
            if (prevButton) prevButton.disabled = currentPage <= 1;
            if (nextButton) nextButton.disabled = currentPages === 0 || currentPage >= currentPages;
        }
    }

    async function saveDraft() {
        var title = titleInput.value.trim();
        var messageType = typeSelect.value;
        var content = contentInput.value.trim();
        var recipientId = recipientSelect.value.trim();

        if (title === "") {
            showFailure(formStatus, "请填写消息标题。");
            titleInput.focus();
            return;
        }
        if (!/^\d+$/.test(recipientId) || Number(recipientId) <= 0) {
            showFailure(formStatus, "请选择有效的接收人。");
            recipientSelect.focus();
            return;
        }

        saveButton.disabled = true;
        formStatus.textContent = editingId > 0 ? "正在保存修改……" : "正在保存草稿……";

        try {
            if (!window.GHApi) {
                throw new Error("公共请求工具未加载，请检查脚本引用顺序");
            }
            var payload = {
                title: title,
                messageType: messageType,
                recipientId: recipientId,
                content: content
            };
            var result;
            if (editingId > 0) {
                payload.action = "updateDraft";
                payload.id = editingId;
                result = await window.GHApi.post("/api/messages", payload);
            } else {
                payload.action = "createDraft";
                result = await window.GHApi.post("/api/messages", payload);
            }
            var data = result.data || {};
            var savedId = editingId > 0 ? editingId : data.id;
            var savedText = editingId > 0
                    ? "草稿 " + savedId + " 已修改。"
                    : "草稿已保存，编号 " + savedId + "。";
            editingId = 0;
            formStatus.textContent = savedText;
            outboxStatus.textContent = savedText;
            titleInput.value = "";
            contentInput.value = "";
            currentPage = 1;
            if (window.jQuery) {
                window.jQuery("#message_form_modal").modal("hide");
            }
            await loadOutbox();
        } catch (error) {
            showFailure(formStatus, "保存失败：" + (error.message || "请稍后重试。"));
        } finally {
            saveButton.disabled = false;
        }
    }

    function exportCsv() {
        var url = (window.GH_CONTEXT_PATH || "") + "/api/messages"
                + "?action=exportOutbox"
                + "&sendStatus=" + encodeURIComponent(statusSelect ? statusSelect.value : "")
                + "&sortBy=" + encodeURIComponent(sortSelect ? sortSelect.value : "createdAt")
                + "&sortDir=" + encodeURIComponent(dirSelect ? dirSelect.value : "desc");
        // 浏览器直接下载，不经过 GHApi。
        window.location.href = url;
    }

    function escapeHtml(text) {
        return String(text == null ? "" : text)
                .replace(/&/g, "&amp;")
                .replace(/</g, "&lt;")
                .replace(/>/g, "&gt;")
                .replace(/"/g, "&quot;");
    }

    async function printList() {
        // 打印覆盖全部筛选结果：先取报表数据，失败则不打开打印窗口。
        if (printButton) printButton.disabled = true;
        outboxStatus.textContent = "正在准备打印数据……";
        var reportRows;
        var reportTotal;
        try {
            if (!window.GHApi) {
                throw new Error("公共请求工具未加载，请检查脚本引用顺序");
            }
            var result = await window.GHApi.get("/api/messages", {
                action: "reportOutbox",
                sendStatus: statusSelect ? statusSelect.value : "",
                sortBy: sortSelect ? sortSelect.value : "createdAt",
                sortDir: dirSelect ? dirSelect.value : "desc"
            });
            var data = result.data || {};
            reportRows = data.list || [];
            reportTotal = Number(data.total == null ? reportRows.length : data.total);
        } catch (error) {
            showFailure(outboxStatus, "打印数据获取失败：" + (error.message || "请稍后重试。"));
            if (printButton) printButton.disabled = false;
            return;
        }
        if (printButton) printButton.disabled = false;
        outboxStatus.textContent = "打印数据共 " + reportTotal + " 条。";

        var now = new Date();
        var pad = function (value) {
            return value < 10 ? "0" + value : String(value);
        };
        var timeText = now.getFullYear() + "-" + pad(now.getMonth() + 1) + "-" + pad(now.getDate())
                + " " + pad(now.getHours()) + ":" + pad(now.getMinutes()) + ":" + pad(now.getSeconds());
        var statusTextValue = statusSelect && statusSelect.value
                ? (statusSelect.value === "draft" ? "草稿" : "已发送")
                : "全部";

        var rows = reportRows.map(function (message) {
            return "<tr>"
                    + "<td>" + escapeHtml(message.id) + "</td>"
                    + "<td>" + escapeHtml(message.title) + "</td>"
                    + "<td>" + escapeHtml(typeLabel(message.messageType)) + "</td>"
                    + "<td>" + escapeHtml(message.recipientId) + "</td>"
                    + "<td>" + escapeHtml(statusLabel(message.sendStatus)) + "</td>"
                    + "<td>" + escapeHtml(message.sentAt || "未发送") + "</td>"
                    + "</tr>";
        }).join("");

        var html = "<!DOCTYPE html><html><head><meta charset=\"UTF-8\">"
                + "<title>个人消息 - 发件记录</title>"
                + "<style>"
                + "body{font-family:'Microsoft YaHei',Arial,sans-serif;margin:24px;color:#000;}"
                + "h2{margin:0 0 8px;font-size:20px;}"
                + ".meta{font-size:12px;color:#333;margin-bottom:6px;}"
                + "table{border-collapse:collapse;width:100%;font-size:13px;}"
                + "th,td{border:1px solid #444;padding:6px 8px;text-align:left;}"
                + "th{background:#eee;}"
                + "</style></head><body>"
                + "<h2>农业大棚系统 - 发件记录</h2>"
                + "<div class=\"meta\">状态筛选：" + escapeHtml(statusTextValue) + "</div>"
                + "<div class=\"meta\">打印时间：" + escapeHtml(timeText)
                + "　实际条数：" + reportTotal + " 条（全部筛选结果，非当前页）</div>"
                + "<table><thead><tr>"
                + "<th>编号</th><th>标题</th><th>类型</th><th>接收人ID</th><th>状态</th><th>发送时间</th>"
                + "</tr></thead><tbody>"
                + (rows === "" ? "<tr><td colspan=\"6\">当前条件下没有记录</td></tr>" : rows)
                + "</tbody></table>"
                + "</body></html>";

        var printWindow = window.open("", "_blank", "width=980,height=720");
        if (!printWindow) {
            showFailure(outboxStatus, "浏览器拦截了打印窗口，请允许弹出窗口后重试。");
            return;
        }
        printWindow.document.open();
        printWindow.document.write(html);
        printWindow.document.close();
        printWindow.focus();
        printWindow.print();
    }

    if (newDraftButton) {
        newDraftButton.addEventListener("click", async function () {
            editingId = 0;
            await loadRecipients();
            titleInput.value = "";
            recipientSelect.value = "";
            contentInput.value = "";
            formStatus.textContent = "";
            if (modalTitle) {
                modalTitle.textContent = "新建消息草稿";
            }
            saveButton.textContent = "保存草稿";
            if (window.jQuery) {
                window.jQuery("#message_form_modal").modal("show");
            }
            titleInput.focus();
        });
    }

    if (exportButton) {
        exportButton.addEventListener("click", exportCsv);
    }

    if (printButton) {
        printButton.addEventListener("click", printList);
    }

    saveButton.addEventListener("click", saveDraft);
    refreshButton.addEventListener("click", function () {
        currentPage = 1;
        loadOutbox();
        loadOutboxStats();
    });

    if (searchButton) {
        searchButton.addEventListener("click", function () {
            currentPage = 1;
            loadOutbox();
            loadOutboxStats();
        });
    }

    if (resetButton) {
        resetButton.addEventListener("click", function () {
            if (statusSelect) statusSelect.value = "";
            if (sortSelect) sortSelect.value = "createdAt";
            if (dirSelect) dirSelect.value = "desc";
            if (pageSizeSelect) pageSizeSelect.value = "10";
            currentPage = 1;
            loadOutbox();
            loadOutboxStats();
        });
    }

    if (statusSelect) {
        statusSelect.addEventListener("change", function () {
            currentPage = 1;
            loadOutbox();
        });
    }

    [sortSelect, dirSelect, pageSizeSelect].forEach(function (select) {
        if (select) {
            select.addEventListener("change", function () {
                currentPage = 1;
                loadOutbox();
            });
        }
    });

    if (prevButton) {
        prevButton.addEventListener("click", function () {
            if (currentPage > 1) {
                currentPage--;
                loadOutbox();
            }
        });
    }

    if (nextButton) {
        nextButton.addEventListener("click", function () {
            if (currentPages > 0 && currentPage < currentPages) {
                currentPage++;
                loadOutbox();
            }
        });
    }

    loadOutbox();
    loadOutboxStats();
})();
