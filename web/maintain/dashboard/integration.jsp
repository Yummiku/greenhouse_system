<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<%
  request.setAttribute("pageTitle", "集成驾驶舱");
%>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>农业大棚系统 - 集成驾驶舱</title>
  <%@ include file="/home/frame/frame_style.jsp" %>
  <link href="<%= request.getContextPath() %>/assets/admin/layout/css/tech-blue.css?v=20261201" rel="stylesheet" type="text/css"/>
</head>
<body class="page-header-fixed page-quick-sidebar-over-content tech-scope">

<%@ include file="/home/frame/frame_header.jsp" %>

<div class="clearfix"></div>

<div class="page-container">

  <%@ include file="/home/frame/frame_left_sidebar.jsp" %>

  <div class="page-content-wrapper">
    <div class="page-content">

      <%@ include file="/home/frame/frame_page_header.jsp" %>

      <div class="portlet light bordered tech-filter">
        <div class="portlet-body">
          <div class="row tech-row">
            <div class="col-md-3">
              <label>起始日期</label>
              <input type="date" id="dash_start" class="form-control">
            </div>
            <div class="col-md-3">
              <label>结束日期</label>
              <input type="date" id="dash_end" class="form-control">
            </div>
            <div class="col-md-6 text-right" style="padding-top:24px;">
              <button type="button" id="dash_refresh" class="btn default">立即刷新</button>
              <span class="dash-note" id="dash_updated">—</span>
            </div>
          </div>
        </div>
      </div>

      <div class="row tech-row">
        <div class="col-md-3">
          <div class="tech-card is-ok">
            <div class="tech-card-label">成功登录次数</div>
            <div class="tech-card-value" id="card_login_success">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card is-alarm">
            <div class="tech-card-label">失败登录次数</div>
            <div class="tech-card-value" id="card_login_failure">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card">
            <div class="tech-card-label">活跃用户数</div>
            <div class="tech-card-value" id="card_active_users">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card">
            <div class="tech-card-label">操作总数</div>
            <div class="tech-card-value" id="card_op_total">—</div>
          </div>
        </div>
      </div>

      <div class="row tech-row">
        <div class="col-md-3">
          <div class="tech-card" id="card_gh_box">
            <div class="tech-card-label">大棚档案</div>
            <div class="tech-card-value" id="card_gh_total">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card" id="card_device_box">
            <div class="tech-card-label">设备档案</div>
            <div class="tech-card-value" id="card_device_total">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card">
            <div class="tech-card-label">账号</div>
            <div class="tech-card-value" id="card_account_total">—</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card">
            <div class="tech-card-label">个人消息总量</div>
            <div class="tech-card-value" id="card_message_total">—</div>
          </div>
        </div>
      </div>

      <div class="row tech-row">
        <div class="col-md-4">
          <div class="tech-card" id="card_sampling_box">
            <div class="tech-card-label">环境采样条数</div>
            <div class="tech-card-value" id="card_sampling_total">—</div>
          </div>
        </div>
        <div class="col-md-4">
          <div class="tech-card is-alarm" id="card_alarm_box">
            <div class="tech-card-label">活动报警事件</div>
            <div class="tech-card-value" id="card_alarm_active">—</div>
          </div>
        </div>
        <div class="col-md-4">
          <div class="tech-card is-warn" id="card_todo_box">
            <div class="tech-card-label">待办任务</div>
            <div class="tech-card-value" id="card_todo_total">—</div>
          </div>
        </div>
      </div>

      <p class="dash-note tech-readline" id="dash_metric_time"></p>

      <div class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-bar-chart"></i>
            <span class="caption-subject bold">登录趋势与操作模块分布</span>
            <span class="caption-helper" id="dash_range">—</span>
          </div>
        </div>
        <div class="portlet-body">
          <div class="tech-legend margin-bottom-10">
            <span class="item"><span class="dot ok"></span>成功</span>
            <span class="item"><span class="dot alarm"></span>失败</span>
            <span class="item"><span class="dot warn"></span>未接入</span>
            <span class="item"><span class="dot empty"></span>无数据</span>
          </div>
          <div class="row">
            <div class="col-md-6">
              <div id="login_trend"><p class="muted">加载中…</p></div>
            </div>
            <div class="col-md-6">
              <div id="module_chart"><p class="muted">加载中…</p></div>
            </div>
          </div>
        </div>
      </div>

      <p id="dash_status" class="dash-note" role="status" aria-live="polite"></p>

    </div>
  </div>
</div>

<%@ include file="/home/frame/frame_javascript.jsp" %>
<script>window.GH_ROLE_ID = "${sessionScope.loginUser.roleId}";</script>
<script src="<%= request.getContextPath() %>/maintain/dashboard/integration.js"></script>
</body>
</html>

