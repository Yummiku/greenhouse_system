/* 三维只增加同一事件的处置按钮，判定及权限全部由后端完成。 */
window.TwinHeating={async attach(root,eventId){
    const box=document.createElement('div');root.append(box);
    const base=window.GH_CONTEXT_PATH||'';
    async function request(action,data={},post=false){
        const body=new URLSearchParams({action,...data});
        if(post)body.set('csrf_token',document.getElementById('twin-csrf').value);
        const r=await fetch(base+'/api/control'+(post?'':'?'+body),{method:post?'POST':'GET',headers:post?{'content-type':'application/x-www-form-urlencoded'}:{},body:post?body:undefined});
        const result=await r.json();if(!r.ok||result.result_code!==0)throw Error(result.result_msg||'处置读取失败');return result.data;
    }
    async function render(){
        try{
            const h=await request('heating',{event_id:eventId});if(!box.isConnected)return;box.replaceChildren();
            if(!h.configured)return;
            const state=document.createElement('p');state.textContent=`事件 #${eventId} · 模拟低温处置：${h.state}；${h.trouble||''}`;box.append(state);
            const link=document.createElement('a');link.href=base+'/maintain/control/index.jsp?eventId='+encodeURIComponent(eventId);link.textContent='核对同一事件的启停、操作者与回执';box.append(link);
            const operation=h.state==='ready_to_close'?'heat_release':h.disposition_mode==='manual'&&!h.start_command_id&&!h.recovery_sample_id&&h.state!=='closed'?'heat_start':null;
            if(!operation||!window.GH_CAN_CONTROL)return;
            const button=document.createElement('button');button.type='button';button.textContent=operation==='heat_start'?'确认模拟启动加热':'复核恢复并解除报警';box.append(button);
            button.onclick=async()=>{
                if(!confirm(button.textContent+'？对象为事件 #'+eventId+'，执行器为模拟设备。'))return;
                button.disabled=true;try{await request(operation,{event_id:eventId,confirmed:'yes'},true);await render();}catch(e){state.textContent=e.message;}finally{button.disabled=false;}
            };
        }catch(e){if(box.isConnected)box.textContent=e.message+'；无法确认处置状态';}
    }
    await render();
}};
