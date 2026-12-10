<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<% request.setAttribute("pageTitle", "通知公告"); %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
    <title>通知公告</title>
    <%@ include file="/home/frame/frame_style.jsp" %>
    <style>body [id^="notice-"][hidden] { display: none !important; }</style>
</head>
<body class="page-header-fixed" data-notice-api="<%=request.getContextPath()%>/api/work-notices">
<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>
<div class="page-container">
    <%@ include file="/home/frame/frame_left_sidebar.jsp" %>
    <div class="page-content-wrapper"><main class="page-content">
        <%@ include file="/home/frame/frame_page_header.jsp" %>
        <section class="portlet light bordered">
            <p id="notice-summary" aria-live="polite"></p>
            <form id="notice-query" class="form-inline">
                <label>标题 <input name="keyword" type="search" maxlength="100" class="form-control"></label>
                <fieldset id="notice-admin-filters" hidden disabled>
                    <label>状态 <select name="status" class="form-control">
                        <option value="">全部</option><option value="draft">草稿</option>
                        <option value="published">已发布</option><option value="withdrawn">已撤回</option>
                    </select></label>
                    <label>发布人 <input name="publisher" type="search" maxlength="100" class="form-control"></label>
                </fieldset>
                <label>发布日期从 <input name="date_from" type="date" class="form-control"></label>
                <label>至 <input name="date_to" type="date" class="form-control"></label>
                <label>排序 <select name="sort" class="form-control"><option value="newest">最新优先</option><option value="oldest">最早优先</option></select></label>
                <button class="btn green">查询</button>
                <button class="btn default" type="reset">重置</button>
            </form>
            <p id="notice-message" role="status" aria-live="polite"></p>
            <button id="notice-create" type="button" class="btn green" hidden>新增公告</button>
            <button id="notice-print" type="button" class="btn default">打印</button>
            <button id="notice-export" type="button" class="btn default">导出 CSV</button>
            <div class="table-responsive">
                <table class="table table-striped">
                    <thead><tr><th>标题</th><th>状态</th><th>发布人</th><th>发布时间</th><th>更新时间</th><th>操作</th></tr></thead>
                    <tbody id="notice-rows"></tbody>
                </table>
            </div>
            <button id="notice-prev" type="button" class="btn default" disabled>上一页</button>
            <span id="notice-page"></span>
            <button id="notice-next" type="button" class="btn default" disabled>下一页</button>
        </section>
        <dialog id="notice-dialog" class="portlet light bordered" style="width:min(600px, 94vw)">
            <h3 id="notice-title"></h3>
            <div id="notice-body" style="white-space:pre-wrap;overflow-wrap:anywhere"></div>
            <form id="notice-edit">
                <fieldset id="notice-fields">
                    <p><label>标题 <input name="title" maxlength="100" class="form-control" required></label></p>
                    <p><label>正文 <textarea name="body" maxlength="5000" rows="8" class="form-control" required></textarea></label></p>
                </fieldset>
                <p id="notice-error" role="alert"></p>
                <button id="notice-save" type="submit" class="btn green">保存草稿</button>
                <button id="notice-close" type="button" class="btn default">关闭</button>
            </form>
        </dialog>
    </main></div>
</div>
<%@ include file="/home/frame/frame_footer.jsp" %>
<%@ include file="/home/frame/frame_javascript.jsp" %>
<script defer src="<%=request.getContextPath()%>/maintain/todo/notices.js"></script>
</body>
</html>
