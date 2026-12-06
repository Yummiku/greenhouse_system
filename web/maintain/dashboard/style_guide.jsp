<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<%
  request.setAttribute("pageTitle", "蓝色展示规范");
%>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>农业大棚系统 - 蓝色展示规范</title>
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

      <div class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-info"></i>
            <span class="caption-subject bold">展示规范示例</span>
            <span class="caption-helper">示例数据</span>
          </div>
        </div>
      </div>

      <div class="row">
        <div class="col-md-3">
          <div class="tech-card">
            <div class="tech-card-label">指标卡（默认）</div>
            <div class="tech-card-value">128</div>
            <div class="tech-card-note">温度 26.4 ℃</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card is-ok">
            <div class="tech-card-label">正常状态</div>
            <div class="tech-card-value">26.4</div>
            <div class="tech-card-note">湿度 72%</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card is-warn">
            <div class="tech-card-label">待确认 / 过期</div>
            <div class="tech-card-value">8</div>
            <div class="tech-card-note">湿度 40%</div>
          </div>
        </div>
        <div class="col-md-3">
          <div class="tech-card is-alarm">
            <div class="tech-card-label">报警</div>
            <div class="tech-card-value">85%</div>
            <div class="tech-card-note">湿度超上限</div>
          </div>
        </div>
      </div>

      <div class="row">
        <div class="col-md-6">
          <div class="portlet light bordered">
            <div class="portlet-title">
              <div class="caption"><span class="caption-subject bold">条形图</span></div>
            </div>
            <div class="portlet-body">
              <div class="tech-bar-wrap">
                <div class="tech-card-note">示例 1 号棚 · 湿度 72%</div>
                <div class="tech-bar"><span style="width:72%"></span></div>
              </div>
              <div class="tech-bar-wrap">
                <div class="tech-card-note">示例 2 号棚 · 湿度 85%（超限）</div>
                <div class="tech-bar is-danger"><span style="width:85%"></span></div>
              </div>
              <div class="tech-bar-wrap">
                <div class="tech-card-note">示例 3 号棚 · 数据过期</div>
                <div class="tech-bar is-warn"><span style="width:40%"></span></div>
              </div>
            </div>
          </div>
        </div>
        <div class="col-md-6">
          <div class="portlet light bordered">
            <div class="portlet-title">
              <div class="caption"><span class="caption-subject bold">状态标记</span></div>
            </div>
            <div class="portlet-body">
              <p>
                <span class="tech-status is-ok">正常</span>
                <span class="tech-status is-alarm">报警</span>
                <span class="tech-status is-warn">待确认</span>
                <span class="tech-status is-stale">已过期</span>
                <span class="tech-status is-empty">无数据</span>
              </p>
            </div>
          </div>
        </div>
      </div>

      <div class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption"><span class="caption-subject bold">表格</span></div>
        </div>
        <div class="portlet-body">
          <table class="table table-striped table-bordered table-hover">
            <thead>
            <tr>
              <th>设备</th><th>指标</th><th>数值</th><th>采样时间</th><th>来源</th><th>状态</th>
            </tr>
            </thead>
            <tbody>
            <tr>
              <td>示例-温湿度1</td><td>湿度</td><td>72 %</td><td>2026-12-01 09:30</td><td>人工记录</td>
              <td><span class="tech-status is-ok">正常</span></td>
            </tr>
            <tr>
              <td>示例-温湿度1</td><td>湿度</td><td>85 %</td><td>2026-12-01 10:00</td><td>模拟样本</td>
              <td><span class="tech-status is-alarm">报警</span></td>
            </tr>
            <tr>
              <td>示例-温湿度2</td><td>温度</td><td>—</td><td>—</td><td>未绑定</td>
              <td><span class="tech-status is-empty">无数据</span></td>
            </tr>
            </tbody>
          </table>
        </div>
      </div>

      <div class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption"><span class="caption-subject bold">按钮与图例</span></div>
        </div>
        <div class="portlet-body">
          <p>
            <button type="button" class="btn tech-btn primary">主操作</button>
            <button type="button" class="btn tech-btn">次操作</button>
            <button type="button" class="btn default">默认</button>
          </p>
          <div class="tech-legend">
            <span class="item"><span class="dot ok"></span>正常 / 成功</span>
            <span class="item"><span class="dot alarm"></span>报警 / 失败</span>
            <span class="item"><span class="dot warn"></span>待确认 / 未接入</span>
            <span class="item"><span class="dot empty"></span>无数据</span>
            <span class="item"><span class="dot stale"></span>已过期</span>
          </div>
        </div>
      </div>

    </div>
  </div>

</div>

<%@ include file="/home/frame/frame_javascript.jsp" %>
</body>
</html>
