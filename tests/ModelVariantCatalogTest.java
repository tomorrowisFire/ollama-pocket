import com.ollamapocket.app.ModelVariantCatalog;
import java.util.*;
public class ModelVariantCatalogTest{
    static void ok(boolean v,String m){if(!v)throw new AssertionError(m);}
    public static void main(String[] args){
        String page="<a href='/library/qwen3%3A0.6b-q4_K_M'><span>0.6b</span><span>523 MB</span></a>"+
            "<a href='/library/qwen3:0.6b-q8_0'>832MB</a>"+
            "<a href='/library/qwen3:0.6b-q4_K_M'>name only</a>"+
            "<a href='/library/qwen3:235b-cloud'>cloud</a>"+
            "<a href='/library/qwen3:1b-mlx'>3 GB</a>"+
            "<a href='/library/not-qwen:1b'>1 GB</a>";
        List<ModelVariantCatalog.Variant> v=ModelVariantCatalog.parseTags("qwen3",page);
        ok(v.size()==2,"dedupe, exclude cloud/MLX");
        ok(v.get(0).model.equals("qwen3:0.6b-q4_K_M"),"encoded colon");
        ok(v.get(0).bytes==523000000L,"exact advertised bytes");
        ok(v.get(0).quant.equals("Q4_K_M"),"exact quantization");
        ok(v.get(1).bytes==832000000L,"compact unit");
        List<String> f=ModelVariantCatalog.parseFamilies("<a href='/library/qwen3'>Qwen3</a>"+
            "<a href='/alice/llm'>alice/llm</a><a href='/blog/foo'>article</a>"+
            "<a href='https://example.com/library/qwen3'>external</a>");
        ok(f.equals(Arrays.asList("qwen3","alice/llm")),"verified library/community links");
        ok(!ModelVariantCatalog.validFamily("../secret"),"deny traversal");
        ok(ModelVariantCatalog.compareSize(0,8,true)>0,"unknown size last descending");
        ok(ModelVariantCatalog.compareSize(0,8,false)>0,"unknown size last ascending");
        ok(ModelVariantCatalog.columns(340,148,10)==2,"phone");
        ok(ModelVariantCatalog.columns(760,148,10)==4,"tablet");
        ok(ModelVariantCatalog.columns(1100,148,10)==7,"wide screen");
        ok(ModelVariantCatalog.tier(2*ModelVariantCatalog.GIB,true,false,true,false,8,5,3)==4,
            "HF temporary plus registered storage");
        ok(ModelVariantCatalog.tier(ModelVariantCatalog.GIB,false,false,true,false,8,Double.NaN,20)==1,"unknown free memory is not fit");
        ok(ModelVariantCatalog.tier(ModelVariantCatalog.GIB,false,false,true,false,8,9,20)==1,"inconsistent telemetry");
        ok(ModelVariantCatalog.tier(ModelVariantCatalog.GIB,false,false,true,false,Double.NaN,4,20)==4,"unknown total memory");
        ok(ModelVariantCatalog.tier(ModelVariantCatalog.GIB,false,false,true,false,8,4,Double.NaN)==4,"unknown download storage");
        ok(ModelVariantCatalog.tier(2*ModelVariantCatalog.GIB,false,false,true,false,8,5,2.7)==4,"reserve covers actual Ollama pull margin");
        ok(ModelVariantCatalog.tier(2*ModelVariantCatalog.GIB,false,false,true,false,8,5,3.0)==0,"enough storage for pull reserve");
        ok(ModelVariantCatalog.tier(2*ModelVariantCatalog.GIB,false,true,true,false,8,5,0)==0,"installed ignores download reserve");
        ok(ModelVariantCatalog.tier(ModelVariantCatalog.GIB,false,true,true,false,8,4,Double.NaN)==0,"installed does not require download storage");
        ok(Double.isFinite(ModelVariantCatalog.score(1,null,false,false,true,false,Double.NaN,Double.NaN,Double.NaN,0)),"finite rank despite missing telemetry");
        ok(ModelVariantCatalog.quantPenalty("q4_k_m")==0&&ModelVariantCatalog.quantPenalty(null)==60,"safe quantization rank");
        double a=ModelVariantCatalog.score(2*ModelVariantCatalog.GIB,"Q4_K_M",false,false,true,false,8,5,32,8);
        double b=ModelVariantCatalog.score(8*ModelVariantCatalog.GIB,"Q8_0",false,false,true,false,8,5,32,8);
        ok(a<b,"device-fit ranking before quant preference");
        ok(ModelVariantCatalog.quantization("model-Q4_K_M.gguf").equals("Q4_K_M"),"GGUF quant");
        String q1="Bonsai-27B-Q1_0.gguf";
        ModelVariantCatalog.Variant one=new ModelVariantCatalog.Variant("HF","lmstudio-community/Bonsai-27B-GGUF",q1,3800000000L);
        ok("Q1_0".equals(one.quant),"published Q1_0 GGUF marked unknown");
        ok(one.group().equals(new ModelVariantCatalog.Variant("HF",one.model,"Bonsai-27B-Q4_K_M.gguf",0).group()),"Q1_0 groups with matching sibling");
        ok("Q1_0".equals(ModelVariantCatalog.quantization("model:4b-q1_0")),"case-insensitive terminal format");
        ok("미확인".equals(ModelVariantCatalog.quantization("model-Q1_01.gguf")),"not another Q1 suffix");
        ok("미확인".equals(ModelVariantCatalog.quantization("model-Q1_0_g128.gguf")),"not fork-specific label");
        ok("미확인".equals(ModelVariantCatalog.quantization("model-XQ1_0.gguf")),"not an embedded token");
        ok(ModelVariantCatalog.quantPenalty("Q1_0")==ModelVariantCatalog.quantPenalty(null),"classification must not raise recommendation");
        ok(!ModelVariantCatalog.recommendableQuantization("q1_0"),"unverified Q1_0 excluded from suggested variants");
        ok(!ModelVariantCatalog.recommendableQuantization("미확인")&&!ModelVariantCatalog.recommendableQuantization(null),"unknown stays excluded");
        ok(ModelVariantCatalog.recommendableQuantization("Q4_K_M"),"known recommended Q4 unaffected");
        System.out.println("PASS: ModelVariantCatalog, including 10 Q1_0 regressions");
    }
}
