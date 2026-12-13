/* Three.js r160, bundled locally. Coordinates are illustrative, identities are live bindings. */
(function () {
    'use strict';
    window.Twin3D = {create(host, onHouse, onDevice) {
        const T=window.THREE;
        if(!T)throw Error('3D组件未加载');
        const renderer=new T.WebGLRenderer({antialias:true,alpha:false});
        renderer.setPixelRatio(Math.min(devicePixelRatio,2));renderer.setClearColor(0x091b2a);
        renderer.outputColorSpace=T.SRGBColorSpace;renderer.domElement.setAttribute('aria-label','三维大棚，可拖动旋转，滚轮缩放');
        const layer=document.createElement('div');layer.className='three-labels';host.append(renderer.domElement,layer);
        const scene=new T.Scene(),camera=new T.PerspectiveCamera(42,1,.1,2000),target=new T.Vector3();
        scene.add(new T.HemisphereLight(0xc9f6ff,0x244b40,2.4));
        const sun=new T.DirectionalLight(0xffe8c4,3);sun.position.set(15,25,10);scene.add(sun);
        let group=new T.Group(),labels=[],radius=36,yaw=.65,pitch=.82,scale=1,signature='',drag=null,dirty=true,disposed=false;
        scene.add(group);
        const tones={danger:0xff7e92,warning:0xf4c66d,normal:0x69dfbd,muted:0x91b2cc};
        function material(color,opacity=1){return new T.MeshStandardMaterial({color,roughness:.55,metalness:.25,transparent:opacity<1,opacity,depthWrite:opacity===1,side:T.DoubleSide});}
        function mesh(geo,mat,x,y,z,parent=group){const m=new T.Mesh(geo,mat);m.position.set(x,y,z);parent.add(m);return m;}
        function box(x,y,z,w,h,d,mat,parent){return mesh(new T.BoxGeometry(w,h,d),mat,x,y,z,parent);}
        function rod(a,b,r,mat,parent){const va=new T.Vector3(...a),vb=new T.Vector3(...b),delta=vb.clone().sub(va);const m=mesh(new T.CylinderGeometry(r,r,delta.length(),8),mat,...va.clone().add(vb).multiplyScalar(.5).toArray(),parent);m.quaternion.setFromUnitVectors(new T.Vector3(0,1,0),delta.normalize());return m;}
        function label(text,position,action,kind,id){const b=document.createElement('button');b.type='button';b.className='three-label '+kind;b.textContent=text;b.setAttribute('aria-label',text+'，点击查看');b.dataset[kind==='device'?'devicePk':'house']=id;b.onclick=action;layer.append(b);labels.push({b,p:position});}
        function house(x,z,w,d,inside){
            const g=new T.Group();g.position.set(x,0,z);group.add(g);
            const frame=material(0xa7d1cd),glass=material(0x85d8d2,inside?.10:.22),soil=material(0x283d30),green=material(0x4fba7a);
            box(0,-.15,0,w+.7,.3,d+.7,material(0x20484b),g);
            const eave=3.1,top=4.7;
            for(let i=0;i<=8;i++){
                const zz=-d/2+d*i/8;
                const pts=[new T.Vector3(-w/2,0,zz),new T.Vector3(-w/2,eave,zz),new T.Vector3(-w*.3,top-.25,zz),new T.Vector3(0,top,zz),new T.Vector3(w*.3,top-.25,zz),new T.Vector3(w/2,eave,zz),new T.Vector3(w/2,0,zz)];
                mesh(new T.TubeGeometry(new T.CatmullRomCurve3(pts),32,.045,6,false),frame,0,0,0,g);
            }
            [-w/2,0,w/2].forEach(xx=>rod([xx,xx===0?top:eave,-d/2],[xx,xx===0?top:eave,d/2],.045,frame,g));
            [-1,1].forEach(s=>{
                box(s*w/2,eave/2,0,.025,eave,d,glass,g);
                const roof=mesh(new T.PlaneGeometry(Math.hypot(w/2,top-eave),d),glass,s*w/4,(eave+top)/2,0,g);
                roof.rotation.x=-Math.PI/2;roof.rotation.y=s*Math.atan2(top-eave,w/2);
            });
            box(0,1.2,d/2,1.3,2.4,.06,material(0x64bdc2,.22),g);
            if(inside){
                for(let r=0;r<4;r++){
                    const xx=(r<2?-1:1)*(1.3+(r%2)*1.5);
                    box(xx,.08,0,1.05,.18,d-1.3,soil,g);
                    const count=Math.min(20,Math.floor(d*1.1));
                    for(let j=0;j<count;j++){
                        const zz=-d/2+.8+j*(d-1.6)/Math.max(1,count-1);
                        rod([xx,.2,zz],[xx,.65,zz],.022,green,g);
                        for(let k=0;k<3;k++){const leaf=mesh(new T.SphereGeometry(.23,6,4),green,xx+Math.cos(k*2.1)*.12,.48+k*.09,zz,g);leaf.scale.set(1,.35,1.7);leaf.rotation.z=k*1.2;}
                    }
                }
                box(0,.015,0,1.2,.03,d,material(0x799b98),g);
            }
            return g;
        }
        function clear(){group.traverse(o=>{o.geometry?.dispose();if(o.material){(Array.isArray(o.material)?o.material:[o.material]).forEach(m=>m.dispose());}});scene.remove(group);group=new T.Group();scene.add(group);layer.replaceChildren();labels=[];}
        function show(data){
            const key=JSON.stringify(data);if(key===signature)return;signature=key;clear();
            const selected=data.selected;
            if(selected){
                // Dimensions are normalized for legibility; this is not an installation survey.
                const w=9,d=17;house(0,0,w,d,true);radius=27;
                const bindings=[...new Map(data.devices.filter(v=>String(v.greenhouse_id)===String(selected.id)).map(v=>[String(v.device_pk),v])).values()];
                bindings.forEach((v,i)=>{
                    const soil=String(v.metric_type).startsWith('soil_'),control=v.device_type==='control';
                    const x=(i%2===0?-1:1)*3.35,z=-6.4+Math.floor(i/2)*12.8/Math.max(1,Math.ceil(bindings.length/2)-1),y=soil?.6:2.3;
                    const tint=tones[data.tones[String(v.device_pk)]]||tones.muted,body=material(control?0x4d738a:0xe5e9d8),accent=material(tint);
                    rod([x,3.5,z],[x,y+.28,z],.025,material(0x526f76));
                    box(x,y,z,control?.7:.42,control?.55:.55,.32,body).userData.devicePk=v.device_pk;
                    mesh(new T.SphereGeometry(.075,12,8),accent,x,y+.12,z+.19);
                    if(soil)rod([x,y-.27,z],[x,.05,z],.045,material(0xb2bfc1));
                    else rod([x+.12,y+.28,z],[x+.12,y+.7,z],.02,material(0x9daeb2));
                    const halo=mesh(new T.TorusGeometry(.34,.018,6,32),accent,x,y,z);halo.rotation.x=Math.PI/2;
                    label(v.device_name||v.device_code||('设备 #'+v.device_pk),new T.Vector3(x,y+.55,z),()=>onDevice(v.device_pk),'device',v.device_pk);
                });
            }else{
                const n=data.houses.length,cols=Math.max(1,Math.ceil(Math.sqrt(n))),rows=Math.ceil(n/cols);
                radius=Math.max(28,Math.max(cols*13,rows*20)*1.05);
                data.houses.forEach((h,i)=>{const x=(i%cols-(cols-1)/2)*13,z=(Math.floor(i/cols)-(rows-1)/2)*20;house(x,z,9,15,false).userData.houseId=h.id;label(h.name,new T.Vector3(x,5.6,z),()=>onHouse(h.id),'house',h.id);});
            }
            const extent=selected?28:Math.max(35,radius*1.6);
            box(0,-.5,0,extent,.4,extent,material(0x123c3f));
            const grid=new T.GridHelper(extent,Math.ceil(extent/2),0x3c7d79,0x1b4c4c);grid.position.y=-.27;group.add(grid);
            dirty=true;
        }
        function reset(){yaw=.65;pitch=.82;scale=1;target.set(0,1,0);dirty=true;}
        function zoom(delta){scale=Math.max(.4,Math.min(2.5,scale+delta));dirty=true;return scale;}
        function resize(){const r=host.getBoundingClientRect();renderer.setSize(r.width,r.height,false);camera.aspect=r.width/Math.max(1,r.height);camera.updateProjectionMatrix();dirty=true;}
        const observer=new ResizeObserver(resize);observer.observe(host);
        const canvas=renderer.domElement;
        canvas.addEventListener('pointerdown',e=>{if(e.button!==0)return;drag={x:e.clientX,y:e.clientY,sx:e.clientX,sy:e.clientY,moved:false,pan:e.shiftKey};canvas.setPointerCapture(e.pointerId);});
        canvas.addEventListener('pointermove',e=>{if(!drag)return;if(Math.hypot(e.clientX-drag.sx,e.clientY-drag.sy)>5)drag.moved=true;const dx=e.clientX-drag.x,dy=e.clientY-drag.y;if(drag.pan){target.x-=dx*.025/scale;target.z-=dy*.025/scale;}else{yaw-=dx*.007;pitch=Math.max(.16,Math.min(1.48,pitch+dy*.006));}drag.x=e.clientX;drag.y=e.clientY;dirty=true;});
        canvas.addEventListener('pointerup',e=>{
            if(!drag||drag.moved)return;
            const rect=canvas.getBoundingClientRect(),ray=new T.Raycaster();ray.setFromCamera(new T.Vector2((e.clientX-rect.left)/rect.width*2-1,-(e.clientY-rect.top)/rect.height*2+1),camera);
            for(const hit of ray.intersectObjects(group.children,true)){
                let o=hit.object;
                while(o){if(o.userData.devicePk){onDevice(o.userData.devicePk);return;}if(o.userData.houseId){onHouse(o.userData.houseId);return;}o=o.parent;}
            }
        });
        ['pointerup','pointercancel','lostpointercapture'].forEach(t=>canvas.addEventListener(t,()=>drag=null));
        canvas.addEventListener('wheel',e=>{e.preventDefault();zoom(e.deltaY<0?.08:-.08);document.getElementById('zoom-level').textContent=Math.round(scale*100)+'%';},{passive:false});
        host.addEventListener('keydown',e=>{if(e.target!==host)return;if(e.key.startsWith('Arrow')){e.preventDefault();if(e.key==='ArrowLeft')yaw-=.12;if(e.key==='ArrowRight')yaw+=.12;if(e.key==='ArrowUp')pitch=Math.max(.16,pitch-.08);if(e.key==='ArrowDown')pitch=Math.min(1.48,pitch+.08);dirty=true;}});
        canvas.addEventListener('webglcontextlost',e=>{e.preventDefault();document.getElementById('twin-notice').textContent='3D图形上下文已丢失，请刷新页面或启用浏览器图形加速。业务读数不受影响。';});
        function frame(){if(disposed)return;requestAnimationFrame(frame);if(document.hidden||!dirty)return;dirty=false;const r=radius/scale;camera.position.set(target.x+Math.sin(yaw)*Math.cos(pitch)*r,target.y+Math.sin(pitch)*r,target.z+Math.cos(yaw)*Math.cos(pitch)*r);camera.lookAt(target);renderer.render(scene,camera);labels.forEach(({b,p})=>{const v=p.clone().project(camera);b.hidden=v.z>1||v.z< -1||Math.abs(v.x)>1.15||Math.abs(v.y)>1.15;b.style.left=(v.x*.5+.5)*100+'%';b.style.top=(-v.y*.5+.5)*100+'%';});}
        resize();frame();
        window.addEventListener('pagehide',()=>{disposed=true;observer.disconnect();clear();renderer.dispose();},{once:true});
        return {show,reset,zoom,renderer,camera};
    }};
})();
