package greenhouse.greenhouse;
public class MappingSamplingPolicyCheck {
 public static void main(String[] args){int count=0;
 String[][] units={{"air_temperature","℃"},{"air_humidity","%"},{"soil_temperature","℃"},{"soil_moisture","%"},{"illuminance","lx"}};
 for(String[] pair:units){if(!MappingSamplingPolicy.reason("enabled","sensor",pair[0],pair[1]).isEmpty())throw new AssertionError();count++;if(MappingSamplingPolicy.reason("enabled","sensor",pair[0],"wrong").isEmpty())throw new AssertionError();count++;}
 for(String[] v:new String[][]{{"disabled","sensor","air_humidity","%"},{"enabled","control","air_humidity","%"},{"enabled","unknown","air_humidity","%"},{"enabled","sensor","control","-"},{"enabled","sensor","bad","%"},{"enabled","sensor","air_humidity",""}}){if(MappingSamplingPolicy.reason(v[0],v[1],v[2],v[3]).isEmpty())throw new AssertionError();count++;}
 System.out.println("PASS "+count+" mapping policy cases");
 }
}
