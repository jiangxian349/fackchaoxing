package dev.cx.study.hook;

import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import android.content.pm.ApplicationInfo;
import dev.cx.study.ui.HostPanel;
import java.util.function.Consumer;
import java.util.ArrayDeque;

/** Add one self-contained entry to the host settings. Existing click handlers
 * and view identifiers are untouched. A standalone launcher remains available. */
final class MenuEntry {
    private static final String TAG="dev.cx.study.menu";
    private MenuEntry(){}
    static boolean isSettings(Activity a){
        return "com.chaoxing.mobile.main.branch.AppSettingActivity".equals(a.getClass().getName());
    }
    private static int dp(Activity a,float size){
        return Math.round(size*a.getResources().getDisplayMetrics().density);
    }
    private static TextView findLabel(View root){
        ArrayDeque<View> nodes=new ArrayDeque<>();
        nodes.add(root);
        TextView second=null;
        while(!nodes.isEmpty()){
            View v=nodes.remove();
            if(v.getVisibility()!=View.VISIBLE)continue;
            if(v instanceof TextView){
                String label=((TextView)v).getText().toString().trim();
                if("账号管理".equals(label))return (TextView)v;
                if("消息设置".equals(label)||"通用".equals(label))second=(TextView)v;
            }
            if(v instanceof ViewGroup){
                ViewGroup group=(ViewGroup)v;
                for(int i=0;i<group.getChildCount();i++)nodes.add(group.getChildAt(i));
            }
        }
        return second;
    }
    static boolean configPage(Activity a){
        return a.getIntent()!=null && "config".equals(a.getIntent().getStringExtra("cx_page"));
    }
    static boolean add(Activity a,ApplicationInfo info,Consumer<String> logger) {
        View decor=a.getWindow().getDecorView();
        if(decor.findViewWithTag(TAG)!=null)return true;
        TextView anchor=findLabel(decor);
        if(anchor==null)return false;
        View row=anchor;
        LinearLayout list=null;
        while(row.getParent() instanceof ViewGroup){
            ViewGroup p=(ViewGroup)row.getParent();
            if(p instanceof LinearLayout && ((LinearLayout)p).getOrientation()==LinearLayout.VERTICAL
                    && p.getChildCount()>1 && p.getWidth()>=decor.getWidth()*0.75f
                    && !(p instanceof TableLayout) && !p.isClickable()){
                list=(LinearLayout)p;break;
            }
            row=p;
        }
        if(list==null)return false;
        int index=list.indexOfChild(row);
        if(index<0)return false;
        LinearLayout entry=new LinearLayout(a);
        entry.setOrientation(LinearLayout.HORIZONTAL);
        entry.setTag(TAG);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        entry.setMinimumHeight(dp(a,53));
        int[] pos=new int[2],base=new int[2];
        anchor.getLocationInWindow(pos);list.getLocationInWindow(base);
        int inset=pos[0]-base[0]+anchor.getPaddingLeft();
        if(inset<dp(a,8)||inset>dp(a,54))inset=dp(a,16);
        entry.setPadding(inset,dp(a,10),dp(a,16),dp(a,10));
        Drawable background=row.getBackground();
        if(background!=null&&background.getConstantState()!=null)
            entry.setBackground(background.getConstantState().newDrawable(a.getResources()).mutate());
        TypedValue highlight=new TypedValue();
        if(a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,highlight,true)&&highlight.resourceId!=0)
            entry.setForeground(a.getDrawable(highlight.resourceId));
        TextView label=new TextView(a);
        label.setText("学伴");
        label.setTextSize(TypedValue.COMPLEX_UNIT_PX,anchor.getTextSize());
        label.setTextColor(anchor.getTextColors());
        entry.addView(label,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        TextView arrow=new TextView(a);
        arrow.setText("›");
        arrow.setTextSize(26);
        arrow.setTextColor(anchor.getTextColors());
        arrow.setAlpha(.42f);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        entry.addView(arrow);
        entry.setFocusable(true);
        entry.setOnClickListener(v->{
            try{
                a.startActivity(new Intent(a,a.getClass()).putExtra("cx_page","config"));
                v.postDelayed(()->{
                    if(a.hasWindowFocus() && !a.isFinishing() && !a.isDestroyed() && !HostPanel.visible(a))
                        HostPanel.show(a,info,logger,false);
                },650);
            }catch(RuntimeException e){
                HostPanel.show(a,info,logger,false);
            }
        });
        list.addView(entry,index+1,new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
        return true;
    }
}
