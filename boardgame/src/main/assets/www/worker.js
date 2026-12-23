importScripts('rules.js','engine.js');
onmessage=e=>{const{id,q}=e.data;let r;try{r=Engine.think(q);}catch(x){r={error:String(x)};}postMessage({id,r});};
