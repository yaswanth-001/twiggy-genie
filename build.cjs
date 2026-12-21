const path=require("node:path");
const modules=[path.resolve("node_modules"),...(process.env.NODE_PATH||"").split(path.delimiter).filter(Boolean),"node_modules"];
require("webpack")({
  mode:"production", entry:"./web/App.jsx",
  output:{path:path.resolve("src/main/resources/static"),filename:"app.js"},
  resolve:{modules},resolveLoader:{modules},
  module:{rules:[{test:/\.jsx$/,loader:"babel-loader",options:{presets:[require.resolve("@babel/preset-react")]}}]}
},(error,stats)=>{
  if(error||stats.hasErrors()){console.error(error||stats.toString({all:false,errors:true}));process.exitCode=1}
  else console.log("Built app.js");
});
