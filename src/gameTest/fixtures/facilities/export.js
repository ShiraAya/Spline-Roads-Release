// Run in Blockbench 5.0.7 (desktop developer console). Returns the actual codec output.
// Save the three model strings next to the generated PNG for the corresponding packaging tests.
(async () => {
    async function make(format) {
        newProject(Formats[format]);
        Project.name = 'fixture';
        Project.geometry_name = 'fixture';
        Project.texture_width = Project.texture_height = 32;
        const c = document.createElement('canvas');
        c.width = c.height = 32;
        const ctx = c.getContext('2d');
        ctx.fillStyle = '#e39848'; ctx.fillRect(0, 0, 32, 32);
        ctx.fillStyle = '#30b7ce'; ctx.fillRect(0, 0, 8, 32);
        ctx.fillStyle = '#fcdf7e'; ctx.fillRect(0, 0, 32, 8);
        const png = c.toDataURL();
        const texture = new Texture({name:'fixture.png'}).fromDataURL(png).add(false);
        await new Promise(ok => setTimeout(ok, 250));
        const j = format === 'java_block';
        const x = j ? 8 : 0;
        const point = (a,b,c) => [a+x,b,c+x];
        const root = new Group({name:'frame', origin:point(0,0,0)}).init();
        const lamp = new Group({name:'[Light]dengpao', origin:point(6,16,0), rotation:[0,0,j?0:30]}).addTo(root).init();
        function cube(name,from,to,parent) {
            const el = new Cube({name, from:point(...from), to:point(...to), box_uv:false, autouv:0}).addTo(parent).init();
            for(const face of Object.values(el.faces)){face.texture=texture.uuid;face.uv=[0,0,16,16];}
        }
        cube('foot', [-10,0,-4], [10,2,4],root);
        cube('left_leg', [-9,2,-1], [-7,16,1],root);
        cube('right_leg',[7,2,-1],[9,16,1],root);
        cube('bar',[-9,16,-2],[9,18,2],root);
        cube('bulb',[6,18,-2],[14,22,2],lamp);
        Canvas.updateAll();
        return {png, json: j ? Codecs.java_block.compile() : Codecs.bedrock.compile(), native:Codecs.project.compile({bitmaps:true})};
    }
    return {java:await make('java_block'),bedrock:await make('bedrock'),free:await make('free')};
})()
