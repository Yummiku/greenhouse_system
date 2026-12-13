package greenhouse.threshold;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.*;

/** Called only after existing bound WeChat identity validation. Same project-wide read scope as PC. */
public final class ThresholdMobileQueries {
    private ThresholdMobileQueries(){}
    public static Object read(HttpServletRequest q,String action)throws SQLException {
        var dao=new ThresholdRuleDao();
        if(action.equals("detail")){var row=dao.detail(id(q.getParameter("id")));if(row==null)throw new IllegalArgumentException("规则不存在或已删除");return row;}
        if(!Set.of("list","stats").contains(action))throw new IllegalArgumentException("仅支持规则列表、详情和统计");
        String house=q.getParameter("greenhouseId"),metric=q.getParameter("metric");
        if(house!=null&&!house.isBlank())id(house);
        if(metric!=null&&!metric.isBlank()&&!Set.of("air_temperature","air_humidity","soil_temperature","soil_moisture","illuminance").contains(metric))throw new IllegalArgumentException("指标无效");
        var rows=dao.listRules().stream().filter(r->house==null||house.isBlank()||house.equals(r.get("greenhouseId"))).filter(r->metric==null||metric.isBlank()||metric.equals(r.get("metricType"))).toList();
        var stats=Map.of("total",rows.size(),"enabled",rows.stream().filter(r->Boolean.TRUE.equals(r.get("enabled"))).count(),"effective",rows.stream().filter(r->Boolean.TRUE.equals(r.get("enabled"))&&Boolean.TRUE.equals(r.get("greenhouseValid"))).count());
        if(action.equals("stats"))return stats;int page=1;try{if(q.getParameter("page")!=null)page=Integer.parseInt(q.getParameter("page"));}catch(NumberFormatException e){throw new IllegalArgumentException("页码无效");}if(page<1||page>1000000)throw new IllegalArgumentException("页码无效");page=Math.min(page,Math.max(1,(rows.size()+9)/10));int from=(page-1)*10;
        return Map.of("items",rows.subList(Math.min(from,rows.size()),Math.min(from+10,rows.size())),"total",rows.size(),"page",page,"stats",stats);
    }
    private static long id(String value){try{long id=Long.parseLong(value);if(id>0)return id;}catch(Exception ignored){}throw new IllegalArgumentException("编号无效");}
}
