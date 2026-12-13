<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>农业大棚系统 - 数字孪生园区</title>
  <link rel="stylesheet" href="<%=request.getContextPath()%>/maintain/twin/twin.css?v=20261209-3d">
</head>
<body class="twin-body">
<%@ include file="twin-shell.jspf" %>
<script>window.GH_CONTEXT_PATH = "<%=request.getContextPath()%>";</script>
<script src="<%=request.getContextPath()%>/assets/app/js/app-api.js"></script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin-alarm.js?v=20261209-3d"></script>
<script src="<%=request.getContextPath()%>/assets/vendor/three-r160/three.min.js"></script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin-3d.js?v=20261209-3d"></script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin.js?v=20261209-3d"></script>
</body>
</html>
