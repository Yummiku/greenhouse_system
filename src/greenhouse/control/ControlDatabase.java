package greenhouse.control;

import device.dao.Db;
import java.sql.*;
import java.time.*;
import java.util.*;

final class ControlDatabase {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    static Connection open()throws SQLException{return new Db("greenhouse_system").getConnection();}
    static void bind(PreparedStatement s,Object...args)throws SQLException{for(int i=0;i<args.length;i++)s.setObject(i+1,args[i] instanceof LocalDateTime t?Timestamp.valueOf(t):args[i]);}
    static int update(Connection c,String sql,Object...args)throws SQLException{try(var s=c.prepareStatement(sql)){bind(s,args);return s.executeUpdate();}}
    static long insert(Connection c,String sql,Object...args)throws SQLException{try(var s=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)){bind(s,args);s.executeUpdate();try(var r=s.getGeneratedKeys()){r.next();return r.getLong(1);}}}
    static List<Map<String,Object>> rows(Connection c,String sql,Object...args)throws SQLException {
        List<Map<String,Object>> list=new ArrayList<>();try(var s=c.prepareStatement(sql)){bind(s,args);try(var r=s.executeQuery()){while(r.next()){Map<String,Object> m=new LinkedHashMap<>();for(int i=1;i<=r.getMetaData().getColumnCount();i++)m.put(r.getMetaData().getColumnLabel(i),r.getObject(i));list.add(m);}}}return list;
    }
    static Map<String,Object> one(Connection c,String sql,Object...args)throws SQLException{var a=rows(c,sql,args);return a.isEmpty()?null:a.get(0);}
    static long number(Map<String,Object> m,String k){return ((Number)m.get(k)).longValue();}
    static String text(Map<String,Object> m,String k){return Objects.toString(m.get(k),"");}
    static long positive(String v){try{long n=Long.parseLong(v);if(n>0)return n;}catch(Exception ignored){}throw new IllegalArgumentException("编号或版本无效");}
}
