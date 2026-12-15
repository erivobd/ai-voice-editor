import express from "express";
import path from "node:path";
import { fileURLToPath } from "node:url";
const app=express();const PORT=Number(process.env.PORT||3000);
const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
app.use(express.json({limit:"2mb"}));
app.get("/api/health",(_req,res)=>res.json({ok:true,app:"ERIVO Motion Studio",geminiConfigured:Boolean(process.env.GEMINI_API_KEY),pipeline:"foundation-scaffold"}));
if(process.env.NODE_ENV==="production"){app.use(express.static(path.join(root,"dist")));app.get("*",(_req,res)=>res.sendFile(path.join(root,"dist","index.html")));}
app.listen(PORT,"0.0.0.0",()=>console.log(`ERIVO Motion Studio listening on ${PORT}`));
