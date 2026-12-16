<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<% request.setAttribute("pageTitle", "采集任务"); %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>农业大棚系统 - 采集任务</title>
  <%@ include file="/home/frame/frame_style.jsp" %>
  <link rel="stylesheet" href="<%=request.getContextPath()%>/maintain/collector/task.css">
</head>
<body class="page-header-fixed page-quick-sidebar-over-content">

<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>

<div class="page-container">
  <%@ include file="/home/frame/frame_left_sidebar.jsp" %>

  <div class="page-content-wrapper">
    <main class="page-content">
      <%@ include file="/home/frame/frame_page_header.jsp" %>

      <p id="task-message" role="status" aria-live="polite">正在加载采集任务……</p>

      <div id="run-status" class="task-status" role="status" aria-live="polite"></div>
      <div id="schedule-info" class="task-hint" role="note"></div>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-refresh"></i>
            <span class="caption-subject bold">任务概况</span>
            <span class="caption-helper">执行器仍为系统计划任务，这里管配置与状态</span>
          </div>
        </div>
        <div class="portlet-body">
          <div id="task-summary" class="task-cards"></div>
          <div class="task-toolbar">
            <button type="button" class="btn default btn-sm" id="task-refresh">刷新</button>
            <button type="button" class="btn green btn-sm" id="task-run-now">立即执行一次</button>
            <span class="task-hint" id="run-hint"></span>
          </div>
        </div>
      </section>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-list"></i>
            <span class="caption-subject bold">任务列表</span>
            <span class="caption-helper">停用后采集脚本会跳过该指标</span>
          </div>
        </div>
        <div class="portlet-body">
          <table class="table table-bordered task-table">
            <thead>
            <tr>
              <th>任务名称</th><th>平台</th><th>大棚</th><th>设备</th><th>指标</th>
              <th>周期(分)</th><th>来源</th><th>状态</th><th>最近运行</th>
              <th>最近结果</th><th>新增/重复/拒绝</th><th>操作</th>
            </tr>
            </thead>
            <tbody id="task-rows"><tr><td colspan="12">加载中……</td></tr></tbody>
          </table>
        </div>
      </section>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-clock"></i>
            <span class="caption-subject bold">运行记录</span>
            <span class="caption-helper">最近 50 次，含失败与会话过期</span>
          </div>
        </div>
        <div class="portlet-body">
          <div class="form-inline task-filter">
            <label>任务
              <select class="form-control input-medium" id="run-task">
                <option value="">全部任务</option>
              </select>
            </label>
            <button type="button" class="btn default btn-sm" id="run-refresh">查询</button>
          </div>
          <table class="table table-bordered task-table">
            <thead>
            <tr><th>任务</th><th>指标</th><th>开始</th><th>结束</th><th>状态</th>
              <th>新增</th><th>重复</th><th>拒绝</th><th>说明</th></tr>
            </thead>
            <tbody id="run-rows"><tr><td colspan="9">加载中……</td></tr></tbody>
          </table>
        </div>
      </section>
    </main>
  </div>
</div>

<%@ include file="/home/frame/frame_footer.jsp" %>
<script src="<%=request.getContextPath()%>/maintain/collector/task.js?v=20261209"></script>
<%@ include file="/home/frame/frame_javascript.jsp" %>
</body>
</html>
