<%@ page pageEncoding="UTF-8" %>
<!-- BEGIN JAVASCRIPTS(Load javascripts at bottom, this will reduce page load time) -->
<!-- BEGIN CORE PLUGINS -->
<!--[if lt IE 9]>
<script src="<%= request.getContextPath() %>/assets/global/plugins/respond.min.js"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/excanvas.min.js"></script>
<![endif]-->
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery-migrate.min.js" type="text/javascript"></script>
<!-- IMPORTANT! Load jquery-ui.min.js before bootstrap.min.js to fix bootstrap tooltip conflict with jquery ui tooltip -->
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery-ui/jquery-ui.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/bootstrap/js/bootstrap.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/bootstrap-hover-dropdown/bootstrap-hover-dropdown.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery-slimscroll/jquery.slimscroll.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery.blockui.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/jquery.cokie.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/uniform/jquery.uniform.min.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/global/plugins/bootstrap-switch/js/bootstrap-switch.min.js" type="text/javascript"></script>
<!-- END CORE PLUGINS -->
<script src="<%= request.getContextPath() %>/assets/global/scripts/metronic.js?v=20261129-sidebar" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/admin/layout/scripts/layout.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/admin/layout/scripts/quick-sidebar.js" type="text/javascript"></script>
<script src="<%= request.getContextPath() %>/assets/admin/layout/scripts/demo.js" type="text/javascript"></script>
<script>
    jQuery(document).ready(function() {
        // Enable Metronic's fixed, independently scrollable sidebar on business pages.
        if (document.getElementById("role_sidebar_menu")) {
            document.body.classList.add("page-sidebar-fixed");
        }
        // initiate layout and plugins
        Metronic.init(); // init metronic core components
        Layout.init(); // init current layout
        QuickSidebar.init(); // init quick sidebar
        Demo.init(); // init demo features
    });
</script>
<script src="<%= request.getContextPath() %>/home/frame/frame_menu.js"
        type="text/javascript"></script>

<script>
    window.GH_CONTEXT_PATH = "<%= request.getContextPath() %>";
</script>

<script src="<%= request.getContextPath() %>/assets/app/js/app-api.js"></script>
<script src="<%= request.getContextPath() %>/home/frame/account-menu.js?v=20261210-alarm"></script>
