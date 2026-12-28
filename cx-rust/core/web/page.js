(function runPage(guard, cmd, paired, dom, createReader) {
    'use strict';
    const {clean, writable, controls, label, judgeValue, describe} = createReader(dom, guard, cmd);
    function dispatch(el,name) {
        const W=el.ownerDocument.defaultView;
        el.dispatchEvent(new W.Event(name,{bubbles:true}));
    }
    function setValue(el,value){
        if (el.isContentEditable) el.textContent=value;
        else {
            const w=el.ownerDocument.defaultView;
            const proto=el.tagName==='TEXTAREA'?w.HTMLTextAreaElement.prototype:w.HTMLInputElement.prototype;
            const setter=Object.getOwnPropertyDescriptor(proto,'value')?.set;
            if(setter)setter.call(el,value);else el.value=value;
        }
        for(const name of ['input','change','blur'])dispatch(el,name);
    }
    function write(record) {
        const a=cmd.action, root=record.root;
        if(a.kind==='fill'||a.kind==='text') {
            if(record.numbered)return record.numbered(a.values,paired);
            const nodes=record.inputs || controls(root);
            if(!nodes.length||nodes.some(n=>!writable(n))||nodes.length!==a.values.length)return 'fillcount';
            if(a.kind==='text' && nodes.some((n,i)=>{
                const before=n.isContentEditable?n.textContent:n.value;
                return clean(before) && before!==a.values[i] && clean(before)!=='请输入答案';
            }))return 'filldraft';
            if(!record.text(nodes,a.values))return 'invalid';
            for(let i=0;i<nodes.length;i++){
                if(!record.current(nodes[i]))return 'fillchanged';
                setValue(nodes[i],a.values[i]);
            }
            return 'sent';
        }
        const nodes=record.choices();
        const set=new Set(a.indices);
        if(!set.size||a.indices.some(i=>!Number.isInteger(i)||i<0||i>=nodes.length))return 'invalid';
        const multi=a.kind==='multiple';
        const error=record(nodes, multi ? set : a.indices[0]);
        if(error)return error;
        const hidden=record.hiddenNodes;
        if(hidden.length===1){
            const field=hidden[0];
            const target=a.indices.map(i=>{
                const node=nodes[i];
                return (a.kind==='judge' && node.getAttribute('data-val')) ||node.getAttribute('name')||node.getAttribute('data-key')||label(i);
            });
            // A judge row may have a letter name but submit a boolean. Accept
            // that spelling only if the two labels explicitly identify it.
            let truth='';
            if(a.kind==='judge' && nodes.length===2 && /^[A-Za-z]$/.test(target[0])){
                const values=nodes.map(judgeValue);
                if(values.every(Boolean)&&values[0]!==values[1])truth=values[a.indices[0]];
            }
            if(!record.hidden(field,target,multi,truth))return 'invalid';
        }else if(hidden.length>1)return 'invalid';
        return record.activate(nodes,multi);
    }
    try{
        switch(cmd.phase){
            case 'start':return guard('read',cmd.seq,{describe,prev:cmd.prev});
            case 'apply':return guard('apply',cmd.seq,{write});
            case 'next':return guard('next',cmd.seq,{unconfirmed:cmd.unconfirmed});
            case 'check':case 'drop':return guard(cmd.phase,cmd.seq);
            default:return 'invalid';
        }
    }catch(_){return 'invalid';}
})
