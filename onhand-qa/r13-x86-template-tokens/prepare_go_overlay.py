"""Prepare a measurement-only Rllama overlay inside the isolated QA job checkout."""
import argparse,hashlib
from pathlib import Path
API_SHA="1aa71342a372fc2a0902cc55f43afe91c3a55d06"
ROUTE_SHA="845e220abdc99b6d9d0381159a0a8df5676f3063"
def git_blob(data):
    return hashlib.sha1(b"blob "+str(len(data)).encode("ascii")+b"\0"+data).hexdigest()
def apply(api, route):
    if git_blob(api)!=API_SHA or git_blob(route)!=ROUTE_SHA:
        raise ValueError("WRONG_IMMUTABLE_UPSTREAM")
    api_anchor=b'type DebugInfo struct {\n'
    start=route.index(b'func (s *Server) handleNativeChat(')
    end=route.index(b'func truncateNativeChatMessages(',start)
    scope=route[start:end]
    native_marker=b'\tif req.DebugRenderOnly {\n'
    old=b'\t\t\t\tRenderedTemplate: prompt,\n\t\t\t\tImageCount:       countChatImages(msgs),'
    if api.count(api_anchor)!=1 or scope.count(native_marker)!=1 or scope.count(old)!=1:
        raise ValueError("WRONG_PATCH_SCOPE")
    add=b'''\t\ttokens, err := r.Tokenize(c.Request.Context(), prompt)
\t\tif err != nil {
\t\t\tc.JSON(http.StatusInternalServerError, gin.H{"qa_token_status": "unavailable"})
\t\t\treturn
\t\t}
\t\tqaPromptTokenCount := len(tokens)

'''
    place=scope.index(b'\t\tc.JSON(http.StatusOK, api.ChatResponse{',scope.index(native_marker))
    body=scope[:place]+add+scope[place:]
    body=body.replace(old,b'\t\t\t\tQANativeTemplatePromptTokens: &qaPromptTokenCount,\n\t\t\t\tImageCount:                   countChatImages(msgs),',1)
    new_api=api.replace(api_anchor,api_anchor+b'\tQANativeTemplatePromptTokens *int `json:"qa_native_template_prompt_tokens,omitempty"`\n',1)
    new_route=route[:start]+body+route[end:]
    if new_route.count(b'QANativeTemplatePromptTokens')!=1 or b"RenderedTemplate: prompt" in body:
        raise ValueError("UNSAFE_OVERLAY")
    return new_api,new_route
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("pinned_base",type=Path)
    p.add_argument("separate_overlay",type=Path)
    a=p.parse_args()
    if a.pinned_base.resolve()==a.separate_overlay.resolve():
        raise SystemExit("Refuse editing the pinned source.")
    p1,p2=("api/types.go","server/routes.go")
    new=apply(*(a.pinned_base.joinpath(p).read_bytes() for p in (p1,p2)))
    for p,s in zip((p1,p2),new):
        f=a.separate_overlay/p
        f.parent.mkdir(exist_ok=True,parents=True)
        with f.open("xb") as out:out.write(s)
