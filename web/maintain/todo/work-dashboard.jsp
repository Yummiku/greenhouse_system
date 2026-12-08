<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<%
    request.setAttribute("pageTitle", "待办与公告驾驶舱");
    String techTheme = "/assets/admin/layout/css/tech-blue.css";
    boolean hasTechTheme = application.getResource(techTheme) != null;
%>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
    <meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1">
    <title>待办与公告驾驶舱</title>
    <%@ include file="/home/frame/frame_style.jsp" %>
    <% if (hasTechTheme) { %>
    <link rel="stylesheet" href="<%=request.getContextPath() + techTheme%>">
    <% } %>
    <link rel="stylesheet" href="<%=request.getContextPath()%>/maintain/todo/work-dashboard.css">
</head>
<body class="page-header-fixed<%=hasTechTheme ? " tech-scope" : ""%>" data-dashboard-api="<%=request.getContextPath()%>/api/work-tasks">
<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>
<div class="page-container">
    <%@ include file="/home/frame/frame_left_sidebar.jsp" %>
    <div class="page-content-wrapper"><main class="page-content">
        <%@ include file="/home/frame/frame_page_header.jsp" %>
        <section class="portlet light bordered work-dashboard<%=hasTechTheme ? "" : " work-dashboard-fallback"%>">
            <form id="dashboard-query" class="form-inline">
                <label>创建日期从 <input type="date" name="date_from" class="form-control" required></label>
                <label>至 <input type="date" name="date_to" class="form-control" required></label>
                <button class="btn tech-btn primary work-dashboard-query">查询</button>
                <button id="dashboard-refresh" class="btn default" type="button">立即刷新</button>
            </form>
            <p id="dashboard-time" role="status" aria-live="polite"></p>
            <p id="dashboard-mine"></p>
            <p id="dashboard-summary"></p>
            <div id="dashboard-chart" aria-label="待办状态分布"></div>
            <p>待办按创建日期筛选。公告数量为当前账号可见的有效公告存量。</p>
            <p id="dashboard-feedback"></p>
        </section>
    </main></div>
</div>
<%@ include file="/home/frame/frame_footer.jsp" %>
<%@ include file="/home/frame/frame_javascript.jsp" %>
<script defer src="<%=request.getContextPath()%>/maintain/todo/work-dashboard.js"></script>
</body>
</html>
