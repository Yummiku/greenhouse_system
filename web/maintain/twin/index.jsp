<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" language="java" %>
<%@ include file="/home/frame/login_check.jsp" %>
<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <title>农业大棚系统 - 数字孪生园区</title>
  <link rel="stylesheet" href="<%=request.getContextPath()%>/maintain/twin/twin.css?v=20261206-alarm">
</head>
<body class="twin-body">
<input type="hidden" id="twin-csrf" value="<%=greenhouse.greenhouse.CsrfGuard.token(session)%>">
<%@ include file="twin-shell.jspf" %>
<script>window.GH_CONTEXT_PATH = "<%=request.getContextPath()%>";</script>
<script src="<%=request.getContextPath()%>/assets/app/js/app-api.js"></script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin-alarm.js?v=20261206-alarm"></script>
<script>window.GH_CAN_CONTROL = <%=!"3".equals(String.valueOf(((java.util.Map<?,?>)session.getAttribute("loginUser")).get("roleId")))%>;</script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin-heating.js"></script>
<script src="<%=request.getContextPath()%>/maintain/twin/twin.js?v=20261206-alarm"></script>
</body>
</html>
