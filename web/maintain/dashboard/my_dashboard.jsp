<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<%
  request.setAttribute("pageTitle", "个人驾驶舱");
%>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>农业大棚系统 - 个人驾驶舱</title>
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
          <p class="dash-note" id="dash_range"></p>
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
          <div class="tech-card is-warn">
            <div class="tech-card-label">本人未读消息</div>
            <div class="tech-card-value" id="card_unread">—</div>
          </div>
        </div>
      </div>

      <div class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-bar-chart"></i>
            <span class="caption-subject bold">登录趋势</span>
            <span class="caption-helper" id="login_scope">—</span>
          </div>
        </div>
        <div class="portlet-body">
          <div id="login_trend"><p class="muted">加载中…</p></div>

        </div>
      </div>

      <div class="row">
        <div class="col-md-5">
          <div class="portlet light bordered">
            <div class="portlet-title">
              <div class="caption">
                <span class="caption-subject bold">操作量</span>
              </div>
            </div>
            <div class="portlet-body">
              <div class="row">
                <div class="col-md-4">
                  <div class="muted">总数</div>
                  <div class="dash-num" id="card_op_total">—</div>
                </div>
                <div class="col-md-4">
                  <div class="muted">成功</div>
                  <div class="dash-num" id="card_op_success">—</div>
                </div>
                <div class="col-md-4">
                  <div class="muted">失败 / 拒绝</div>
                  <div class="dash-num" id="card_op_failed">—</div>
                </div>
              </div>
          
            </div>
          </div>
        </div>
        <div class="col-md-7">
          <div class="portlet light bordered">
            <div class="portlet-title">
              <div class="caption">
                <span class="caption-subject bold">操作模块分布</span>
              </div>
            </div>
            <div class="portlet-body">
              <div id="module_chart"><p class="muted">加载中…</p></div>
            </div>
          </div>
        </div>
      </div>

      <p id="dash_status" class="dash-note" role="status" aria-live="polite">加载中…</p>

    </div>
  </div>
</div>

<%@ include file="/home/frame/frame_javascript.jsp" %>
<script>window.GH_ROLE_ID = "${sessionScope.loginUser.roleId}";</script>
<script src="<%= request.getContextPath() %>/maintain/dashboard/my_dashboard.js"></script>
</body>
</html>

