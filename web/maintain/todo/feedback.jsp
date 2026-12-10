<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<% request.setAttribute("pageTitle", "建议反馈"); %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
    <title>建议反馈</title>
    <%@ include file="/home/frame/frame_style.jsp" %>
    <style>body [id^="feedback-"][hidden] { display: none !important; }</style>
</head>
<body class="page-header-fixed" data-feedback-api="<%=request.getContextPath()%>/api/work-feedback">
<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>
<div class="page-container">
    <%@ include file="/home/frame/frame_left_sidebar.jsp" %>
    <div class="page-content-wrapper"><main class="page-content">
        <%@ include file="/home/frame/frame_page_header.jsp" %>
        <section class="portlet light bordered">
            <p id="feedback-summary" aria-live="polite"></p>
            <form id="feedback-query" class="form-inline">
                <label>关键词 <input name="keyword" type="search" maxlength="100" class="form-control"></label>
                <label>状态 <select name="status" class="form-control"><option value="">全部</option><option value="pending">待处理</option><option value="replied">已回复</option><option value="withdrawn">已撤销</option></select></label>
                <label>范围 <select name="scope" class="form-control"><option value="">可见反馈</option><option value="mine">本人提交</option></select></label>
                <label>顺序 <select name="sort" class="form-control"><option value="newest">最新优先</option><option value="oldest">最早优先</option></select></label>
                <button class="btn green">查询</button>
                <button class="btn default" type="reset">重置</button>
            </form>
            <p id="feedback-message" role="status" aria-live="polite"></p>
            <button id="feedback-create" type="button" class="btn green" hidden>提交反馈</button>
            <button id="feedback-print" type="button" class="btn default">打印</button>
            <button id="feedback-export" type="button" class="btn default">导出 CSV</button>
            <div class="table-responsive">
                <table class="table table-striped">
                    <thead><tr><th>标题</th><th>状态</th><th>提交人</th><th>提交时间</th><th>处理人</th><th>回复时间</th><th>操作</th></tr></thead>
                    <tbody id="feedback-rows"></tbody>
                </table>
            </div>
            <button id="feedback-prev" type="button" class="btn default" disabled>上一页</button>
            <span id="feedback-page"></span>
            <button id="feedback-next" type="button" class="btn default" disabled>下一页</button>
        </section>
        <dialog id="feedback-dialog" class="portlet light bordered" style="width:min(600px, 94vw)">
            <h3 id="feedback-title"></h3>
            <div id="feedback-body" style="white-space:pre-wrap;overflow-wrap:anywhere"></div>
            <form id="feedback-edit">
                <fieldset id="feedback-fields">
                    <p><label>标题 <input name="title" maxlength="100" class="form-control" required></label></p>
                    <p><label>正文 <textarea name="body" maxlength="3000" rows="8" class="form-control" required></textarea></label></p>
                </fieldset>
                <fieldset id="feedback-response" hidden disabled><label>回复内容<textarea name="reply_text" rows="5" maxlength="3000" class="form-control" required></textarea></label></fieldset><p id="feedback-error" role="alert"></p>
                <button id="feedback-save" type="submit" class="btn green">提交</button>
                <button id="feedback-close" type="button" class="btn default">关闭</button>
            </form>
        </dialog>
    </main></div>
</div>
<%@ include file="/home/frame/frame_footer.jsp" %>
<%@ include file="/home/frame/frame_javascript.jsp" %>
<script defer src="<%=request.getContextPath()%>/maintain/todo/feedback.js"></script>
</body>
</html>
