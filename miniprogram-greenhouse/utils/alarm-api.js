const api=require('../api');
module.exports={request:(action,data={})=>api.alarm(action,data),clear:()=>api.logout()};
