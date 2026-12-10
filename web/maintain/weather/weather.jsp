<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<% request.setAttribute("pageTitle", "天气管理"); %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>农业大棚系统 - 天气管理</title>
  <%@ include file="/home/frame/frame_style.jsp" %>
  <link rel="stylesheet" href="<%=request.getContextPath()%>/maintain/weather/weather.css">
</head>
<body class="page-header-fixed page-quick-sidebar-over-content">

<%@ include file="/home/frame/frame_header.jsp" %>
<div class="clearfix"></div>

<div class="page-container">
  <%@ include file="/home/frame/frame_left_sidebar.jsp" %>

  <div class="page-content-wrapper">
    <main class="page-content">
      <%@ include file="/home/frame/frame_page_header.jsp" %>

      <p id="weather-message" role="status" aria-live="polite">正在加载天气数据……</p>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-cloud"></i>
            <span class="caption-subject bold">地区配置与获取</span>
            <span class="caption-helper">棚外天气，与棚内环境采样分开存放</span>
          </div>
        </div>
        <div class="portlet-body">
          <div class="weather-toolbar">
            <label>地区
              <select id="weather-region"></select>
            </label>
            <button type="button" class="btn green" id="weather-fetch">获取当前天气</button>
            <button type="button" class="btn default" id="weather-print">打印</button>
            <button type="button" class="btn default" id="weather-export">导出CSV</button>
            <span class="weather-hint" id="weather-source-hint"></span>
          </div>

          <details class="weather-region-box">
            <summary>新增或修改地区</summary>
            <form id="weather-region-form" class="form-inline">
              <input type="hidden" id="region-id">
              <input type="text" class="form-control input-small" id="region-code" placeholder="编号，如 GUZHEN" required>
              <input type="text" class="form-control input-medium" id="region-name" placeholder="地区名称" required>
              <input type="text" class="form-control input-small" id="region-lat" placeholder="纬度">
              <input type="text" class="form-control input-small" id="region-lon" placeholder="经度">
              <label><input type="checkbox" id="region-enabled" checked> 启用</label>
              <button type="submit" class="btn blue btn-sm">保存地区</button>
              <button type="button" class="btn default btn-sm" id="region-reset">清空</button>
            </form>
          </details>
        </div>
      </section>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-bar-chart"></i>
            <span class="caption-subject bold">统计</span>
            <span class="caption-helper">按当前时间范围汇总，未获取时显示 0</span>
          </div>
        </div>
        <div class="portlet-body">
          <div class="form-inline weather-filter">
            <label>从 <input type="date" class="form-control input-small" id="stat-from"></label>
            <label>到 <input type="date" class="form-control input-small" id="stat-to"></label>
            <button type="button" class="btn default btn-sm" id="stat-refresh">刷新统计</button>
          </div>
          <div id="weather-stat" class="weather-stat"></div>
        </div>
      </section>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-list"></i>
            <span class="caption-subject bold">观测历史</span>
            <span class="caption-helper">失败记录也保留，含原因与获取时间</span>
          </div>
        </div>
        <div class="portlet-body">
          <div class="form-inline weather-filter">
            <label>从 <input type="date" class="form-control input-small" id="list-from"></label>
            <label>到 <input type="date" class="form-control input-small" id="list-to"></label>
            <label>来源
              <select class="form-control input-small" id="list-source">
                <option value="">全部</option>
                <option value="api">接口</option>
                <option value="simulated">模拟</option>
              </select>
            </label>
            <label>排序
              <select class="form-control input-small" id="list-sort">
                <option value="desc">时间倒序</option>
                <option value="asc">时间正序</option>
              </select>
            </label>
            <button type="button" class="btn default btn-sm" id="list-refresh">查询</button>
            <span class="weather-hint" id="list-total"></span>
          </div>
          <table class="table table-bordered weather-table">
            <thead>
            <tr>
              <th>地区</th><th>观测时间</th><th>温度(℃)</th><th>湿度(%)</th>
              <th>天气</th><th>风向</th><th>来源</th><th>状态</th><th>失败原因</th><th>获取时间</th><th>操作</th>
            </tr>
            </thead>
            <tbody id="weather-rows"><tr><td colspan="11">加载中……</td></tr></tbody>
          </table>
          <div class="weather-pager">
            <button type="button" class="btn default btn-sm" id="page-prev">上一页</button>
            <span id="page-info">第 1 页</span>
            <button type="button" class="btn default btn-sm" id="page-next">下一页</button>
          </div>
        </div>
      </section>

      <section class="portlet light bordered">
        <div class="portlet-title">
          <div class="caption">
            <i class="icon-pencil"></i>
            <span class="caption-subject bold">人工测试记录</span>
            <span class="caption-helper">人工录入的测试值单独保存，不改原始观测</span>
          </div>
        </div>
        <div class="portlet-body">
          <form id="weather-test-form" class="form-inline">
            <input type="text" class="form-control input-medium" id="test-temp" placeholder="温度(℃)">
            <input type="text" class="form-control input-medium" id="test-humid" placeholder="湿度(%)">
            <input type="text" class="form-control input-medium" id="test-text" placeholder="天气现象">
            <input type="text" class="form-control input-large" id="test-note" placeholder="说明">
            <button type="submit" class="btn blue btn-sm">保存测试记录</button>
          </form>
          <table class="table table-bordered weather-table">
            <thead><tr><th>地区</th><th>测试时间</th><th>温度</th><th>湿度</th><th>天气</th><th>说明</th></tr></thead>
            <tbody id="weather-test-rows"><tr><td colspan="6">加载中……</td></tr></tbody>
          </table>
        </div>
      </section>
    </main>
  </div>
</div>

<%@ include file="/home/frame/frame_footer.jsp" %>
<%@ include file="/home/frame/frame_javascript.jsp" %>
<script src="<%=request.getContextPath()%>/maintain/weather/weather.js"></script>
</body>
</html>
