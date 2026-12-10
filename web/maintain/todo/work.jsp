<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<% request.setAttribute("pageTitle", "待办事项"); %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>待办事项</title>
    <%@ include file="/home/frame/frame_style.jsp" %>
    <style>body [id^="work-"][hidden] { display: none !important; }</style>
</head>
<body class="page-header-fixed" data-work-api="<%=request.getContextPath()%>/api/work-tasks">
<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>
<div class="page-container">
    <%@ include file="/home/frame/frame_left_sidebar.jsp" %>
    <div class="page-content-wrapper"><main class="page-content">
        <%@ include file="/home/frame/frame_page_header.jsp" %>
        <section class="portlet light bordered">
            <p id="work-summary" aria-live="polite"></p>
            <form id="work-query" class="form-inline">
                <label>标题 <input type="search" name="keyword" maxlength="100" class="form-control"></label>
                <label>状态 <select name="status" class="form-control">
                    <option value="">全部</option><option value="pending">待处理</option>
                    <option value="in_progress">处理中</option><option value="completed">已完成</option>
                </select></label>
                <label>大棚 <select name="greenhouse_id" class="form-control"><option value="">全部</option></select></label>
                <label id="work-assignee-filter" hidden>接收人 <select name="assignee_id" class="form-control"><option value="">全部</option></select></label>
                <label>截止日期从 <input type="date" name="date_from" class="form-control"></label>
                <label>至 <input type="date" name="date_to" class="form-control"></label>
                <label>排序 <select name="sort" class="form-control">
                    <option value="due_asc">截止时间升序</option><option value="due_desc">截止时间降序</option>
                    <option value="created_asc">创建时间升序</option><option value="created_desc">创建时间降序</option>
                </select></label>
                <button class="btn green" type="submit">查询</button>
                <button class="btn default" type="reset">重置</button>
            </form>
            <p id="work-message" role="status" aria-live="polite"></p>
            <p id="work-operation" role="status" aria-live="polite" hidden></p>
            <button id="work-create" class="btn green" type="button" style="display:none">新增待办</button>
            <button id="work-print" class="btn default" type="button">打印</button>
            <button id="work-export" class="btn default" type="button">导出 CSV</button>
            <div class="table-responsive">
                <table class="table table-striped">
                    <thead><tr><th>标题</th><th>关联大棚</th><th>接收人</th><th>截止时间</th><th>状态</th><th>操作</th></tr></thead>
                    <tbody id="work-rows"></tbody>
                </table>
            </div>
            <button id="work-prev" type="button" class="btn default" disabled>上一页</button>
            <span id="work-page"></span>
            <button id="work-next" type="button" class="btn default" disabled>下一页</button>
        </section>
        <dialog id="work-dialog" class="portlet light bordered" style="width:min(540px, 94vw)">
            <h3 id="work-dialog-title"></h3>
            <div id="work-detail" style="white-space:pre-wrap;overflow-wrap:anywhere"></div>
            <form id="work-form">
                <fieldset id="work-fields">
                    <p><label>标题 <input name="title" maxlength="100" class="form-control" required></label></p>
                    <p><label>任务说明 <textarea name="description" maxlength="2000" class="form-control" required></textarea></label></p>
                    <p><label>关联大棚 <select name="greenhouse_id" class="form-control"></select></label></p>
                    <p><label>接收人 <select name="assignee_id" class="form-control" required></select></label></p>
                    <p><label>截止时间 <input type="datetime-local" name="due_at" class="form-control" required></label></p>
                </fieldset>
                <fieldset id="work-progress">
                    <label>进度说明 <textarea name="note" maxlength="1000" class="form-control" required></textarea></label>
                </fieldset>
                <p id="work-error" role="alert"></p>
                <button id="work-save" class="btn green" type="submit">确认</button>
                <button id="work-close" class="btn default" type="button">关闭</button>
            </form>
        </dialog>
    </main></div>
</div>
<%@ include file="/home/frame/frame_footer.jsp" %>
<%@ include file="/home/frame/frame_javascript.jsp" %>
<script defer src="<%=request.getContextPath()%>/maintain/todo/work.js"></script>
</body>
</html>
